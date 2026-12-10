package com.example.caseapp.archive;

import com.example.caseapp.audit.AuditService;
import com.example.caseapp.domain.ApprovalRecord;
import com.example.caseapp.domain.ArchiveRecord;
import com.example.caseapp.domain.CaseDocument;
import com.example.caseapp.domain.CaseFile;
import com.example.caseapp.domain.CaseStatus;
import com.example.caseapp.repo.ArchiveRecordRepository;
import com.example.caseapp.repo.CaseFileRepository;
import com.example.caseapp.rules.CaseContext;
import com.example.caseapp.security.CurrentUser;
import com.example.caseapp.service.CaseContextFactory;
import com.example.caseapp.service.NotFoundException;
import com.example.caseapp.service.NotificationService;
import com.example.caseapp.service.RuleEngineService;
import com.example.caseapp.user.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Third-party archival (BRD Stage 5, FR-12, FR-13). Called by the BPMN "Archive documents" service task.
 * One call = one delivery attempt; the process decides what happens next from the returned outcome:
 * <ul>
 *   <li>{@code SUCCESS} - archive confirmed, process closes the case</li>
 *   <li>{@code RETRY} - transient failure, process waits on the "Wait before retry" timer</li>
 *   <li>{@code ESCALATE} - retries exhausted / non-recoverable, process opens "Resolve archival failure"</li>
 * </ul>
 * Requests carry a unique idempotency key so retries never create duplicate archive records.
 */
@Service
public class ArchivalService {

    public static final String SUCCESS = "SUCCESS";
    public static final String RETRY = "RETRY";
    public static final String ESCALATE = "ESCALATE";

    private static final Logger log = LoggerFactory.getLogger(ArchivalService.class);

    private final CaseFileRepository cases;
    private final ArchiveRecordRepository records;
    private final ArchiveClient client;
    private final RuleEngineService rules;
    private final CaseContextFactory contexts;
    private final AuditService audit;
    private final NotificationService notifications;
    private final int maxAttempts;
    private final Duration retryDelay;

    public ArchivalService(CaseFileRepository cases, ArchiveRecordRepository records, ArchiveClient client,
                           RuleEngineService rules, CaseContextFactory contexts, AuditService audit,
                           NotificationService notifications,
                           @Value("${app.archive.max-attempts:4}") int maxAttempts,
                           @Value("${app.archive.retry-delay:PT10S}") String retryDelay) {
        this.cases = cases;
        this.records = records;
        this.client = client;
        this.rules = rules;
        this.contexts = contexts;
        this.audit = audit;
        this.notifications = notifications;
        this.maxAttempts = maxAttempts;
        this.retryDelay = Duration.parse(retryDelay);
    }

    @Transactional
    public String archiveOnce(Long caseId) {
        CaseFile c = load(caseId);
        CaseContext ctx = rules.evaluate(contexts.build(c, "ARCHIVE", CurrentUser.system(), null));
        String snapshot = CaseContextFactory.snapshot(c);
        String key = c.getCaseNumber() + "-R" + c.getSubmissionRound() + "-" + sha256(snapshot).substring(0, 16);
        ArchiveRecord r = records.findByIdempotencyKey(key).orElseGet(() -> {
            ArchiveRecord n = new ArchiveRecord();
            n.setCaseId(c.getId());
            n.setCaseNumber(c.getCaseNumber());
            n.setIdempotencyKey(key);
            n.setVersionsSnapshot(snapshot);
            n.setCreatedAt(Instant.now());
            audit.record(c.getId(), "workflow", "ARCHIVE_REQUESTED", "Idempotency key " + key + ", versions [" + snapshot + "]");
            return records.save(n);
        });
        if (r.getStatus() == ArchiveRecord.Status.SUCCESS) {
            return SUCCESS;
        }
        if (!ctx.isPermitted()) {
            return escalate(r, c, "Archival blocked by rules: " + String.join(" ", ctx.getReasons()));
        }

        ArchiveRequest request = buildRequest(c, r);
        List<String> invalid = validate(request);
        r.setAttempts(r.getAttempts() + 1);
        r.setLastAttemptAt(Instant.now());
        if (!invalid.isEmpty()) {
            return escalate(r, c, "Archive request validation failed: " + String.join("; ", invalid));
        }
        try {
            ArchiveResponse resp = client.submit(request);
            r.setStatus(ArchiveRecord.Status.SUCCESS);
            r.setExternalReference(resp.archiveReference());
            r.setConfirmedAt(resp.confirmedAt());
            r.setLastError(null);
            r.setNextAttemptAt(null);
            c.setArchiveReference(resp.archiveReference());
            c.setArchivedAt(resp.confirmedAt());
            audit.record(c.getId(), "workflow", "ARCHIVE_CONFIRMED", "Archive reference " + resp.archiveReference()
                    + (resp.duplicate() ? " (duplicate suppressed by idempotency key)" : "") + ", attempt " + r.getAttempts());
            return SUCCESS;
        } catch (ArchiveException e) {
            r.setLastError(e.getMessage());
            audit.record(c.getId(), "workflow", "ARCHIVE_ATTEMPT_FAILED", "Attempt " + r.getAttempts() + ": " + e.getMessage());
            markFailed(c);
            if (e.isRetryable() && r.getAttempts() < maxAttempts) {
                r.setStatus(ArchiveRecord.Status.RETRY_SCHEDULED);
                r.setNextAttemptAt(Instant.now().plus(retryDelay));
                log.warn("Archive attempt {} for {} failed; process will retry after {}", r.getAttempts(), c.getCaseNumber(), retryDelay);
                return RETRY;
            }
            return escalate(r, c, "Retries exhausted after " + r.getAttempts() + " attempt(s): " + e.getMessage());
        }
    }

    /** Called before completing the "Resolve archival failure" task: grants a fresh cycle of attempts. */
    @Transactional
    public void resetForManualRetry(Long caseId, String actor) {
        records.findByCaseIdOrderByIdDesc(caseId).stream().findFirst().ifPresent(r -> {
            if (r.getStatus() != ArchiveRecord.Status.SUCCESS) {
                r.setStatus(ArchiveRecord.Status.RETRY_SCHEDULED);
                r.setAttempts(0);
                r.setNextAttemptAt(Instant.now());
            }
            audit.record(caseId, actor, "ARCHIVE_RETRY_REQUESTED", "Manual retry of " + r.getIdempotencyKey());
        });
    }

    @Transactional(readOnly = true)
    public List<ArchiveRecord> forCase(Long caseId) {
        return records.findByCaseIdOrderByIdDesc(caseId);
    }

    // ------------------------------------------------------------------

    private String escalate(ArchiveRecord r, CaseFile c, String reason) {
        r.setStatus(ArchiveRecord.Status.ESCALATED);
        r.setLastError(reason);
        r.setNextAttemptAt(null);
        markFailed(c);
        audit.record(c.getId(), "workflow", "ARCHIVE_ESCALATED", reason);
        String msg = "ACTION NEEDED: archival of " + c.getCaseNumber() + " failed - " + reason;
        notifications.notify(c.getCreatedBy(), c.getId(), msg);
        notifications.notifyAssigneeOrRole(c.getSecondApprover(), Role.SECOND_APPROVER, c.getId(), msg);
        return ESCALATE;
    }

    private void markFailed(CaseFile c) {
        if (c.getStatus() != CaseStatus.ARCHIVAL_FAILED) {
            CaseStatus from = c.getStatus();
            c.setStatus(CaseStatus.ARCHIVAL_FAILED);
            c.setUpdatedAt(Instant.now());
            audit.record(c.getId(), "workflow", "STATUS_CHANGED", from.getLabel() + " → " + CaseStatus.ARCHIVAL_FAILED.getLabel());
        }
    }

    private ArchiveRequest buildRequest(CaseFile c, ArchiveRecord r) {
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("caseNumber", c.getCaseNumber());
        meta.put("title", c.getTitle());
        meta.put("category", c.getCategory());
        meta.put("priority", c.getPriority());
        meta.put("subjectParty", c.getSubjectParty());
        meta.put("createdBy", c.getCreatedBy());
        meta.put("createdAt", String.valueOf(c.getCreatedAt()));
        meta.put("folderPath", c.getFolderPath());
        CaseContextFactory.currentRoundApproval(c, ApprovalRecord.Stage.FIRST)
                .ifPresent(a -> meta.put("firstApprovedBy", a.getActor() + " @ " + a.getDecidedAt()));
        CaseContextFactory.currentRoundApproval(c, ApprovalRecord.Stage.SECOND)
                .ifPresent(a -> meta.put("finalApprovedBy", a.getActor() + " @ " + a.getDecidedAt()));
        List<ArchiveRequest.ArchiveDocument> docs = new ArrayList<>();
        for (CaseDocument d : c.getDocuments()) {
            d.current().ifPresent(v -> docs.add(new ArchiveRequest.ArchiveDocument(d.getId(), d.getName(),
                    d.getDocType().name(), v.getVersionNumber(), v.getOriginalFilename(), v.getContentType(),
                    v.getSha256(), v.getContent())));
        }
        return new ArchiveRequest(r.getIdempotencyKey(), c.getCaseNumber(), meta, docs);
    }

    private static List<String> validate(ArchiveRequest req) {
        List<String> errors = new ArrayList<>();
        for (String k : List.of("caseNumber", "title", "category", "subjectParty", "finalApprovedBy")) {
            String v = req.metadata().get(k);
            if (v == null || v.isBlank()) errors.add("missing metadata '" + k + "'");
        }
        if (req.documents().isEmpty()) errors.add("no documents");
        return errors;
    }

    private CaseFile load(Long id) {
        CaseFile c = cases.findById(id).orElseThrow(() -> new NotFoundException("Case " + id + " not found"));
        c.getDocuments().forEach(d -> d.getVersions().size());
        c.getApprovals().size();
        return c;
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
