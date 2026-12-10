package com.example.caseapp.service;

import com.example.caseapp.audit.AuditService;
import com.example.caseapp.domain.*;
import com.example.caseapp.process.ProcessGateway;
import com.example.caseapp.repo.CaseDocumentRepository;
import com.example.caseapp.repo.CaseFileRepository;
import com.example.caseapp.rules.CaseContext;
import com.example.caseapp.security.CurrentUser;
import jakarta.persistence.criteria.Predicate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.time.ZoneId;
import java.util.*;

/** Case, folder and document management (FR-03, FR-04, FR-05, FR-14). */
@Service
public class CaseService {

    public record CaseForm(String title, String description, String category, String priority,
                           String subjectParty, LocalDate dueDate, String firstApprover, String secondApprover) {
    }

    public record SearchCriteria(String text, CaseStatus status, String owner, String approver,
                                 LocalDate from, LocalDate to, Boolean archived) {
    }

    public record NewContent(String filename, String contentType, byte[] bytes) {
    }

    private final CaseFileRepository cases;
    private final CaseDocumentRepository documents;
    private final RuleEngineService rules;
    private final CaseContextFactory contexts;
    private final AuditService audit;
    private final Set<String> allowedExtensions;
    private final ProcessGateway process;

    public CaseService(CaseFileRepository cases, CaseDocumentRepository documents, RuleEngineService rules,
                       CaseContextFactory contexts, AuditService audit, ProcessGateway process,
                       @Value("${app.documents.allowed-extensions:txt,md,pdf,doc,docx,xls,xlsx,csv,png,jpg,jpeg}") String exts) {
        this.cases = cases;
        this.documents = documents;
        this.rules = rules;
        this.contexts = contexts;
        this.audit = audit;
        this.process = process;
        this.allowedExtensions = new HashSet<>(Arrays.asList(exts.toLowerCase(Locale.ROOT).split("\\s*,\\s*")));
    }

    // ------------------------------------------------------------------ create / edit

    @Transactional
    public CaseFile create(CaseForm form, CurrentUser user) {
        if (!user.has("CASE_ADMIN")) {
            throw new AccessDeniedException("Only an Administrator / Case Creator can create cases.");
        }
        if (form.title() == null || form.title().isBlank()) {
            throw new IllegalArgumentException("Title is required.");
        }
        CaseFile c = new CaseFile();
        apply(c, form);
        c.setCreatedBy(user.username());
        c.setCreatedAt(Instant.now());
        c.setStatus(CaseStatus.DRAFT);
        c.setCaseNumber("TMP-" + UUID.randomUUID().toString().substring(0, 8));
        c.setFolderPath("/pending");
        cases.saveAndFlush(c);
        String number = "CASE-%d-%06d".formatted(Year.now().getValue(), c.getId());
        c.setCaseNumber(number);
        c.setFolderPath("/cases/" + Year.now().getValue() + "/" + number);
        audit.record(c.getId(), user.username(), "CASE_CREATED",
                "Case " + number + " created with folder " + c.getFolderPath());
        cases.flush();
        c.setProcessInstanceId(process.start(c));   // BPMN: Create case folder -> Prepare draft (task for creator)
        return c;
    }

    @Transactional
    public void updateMetadata(Long caseId, CaseForm form, CurrentUser user) {
        CaseFile c = load(caseId);
        requirePermitted(c, "EDIT", user, null);
        apply(c, form);
        c.setUpdatedAt(Instant.now());
        audit.record(c.getId(), user.username(), "METADATA_UPDATED",
                "title=" + c.getTitle() + ", category=" + c.getCategory() + ", priority=" + c.getPriority()
                        + ", subject=" + c.getSubjectParty() + ", approvers=" + c.getFirstApprover() + "/" + c.getSecondApprover());
    }

    @Transactional
    public CaseDocument addDocument(Long caseId, String name, DocumentType type, NewContent content,
                                    String note, CurrentUser user) {
        CaseFile c = load(caseId);
        requirePermitted(c, "EDIT", user, null);
        validate(content);
        CaseDocument d = new CaseDocument();
        d.setCaseFile(c);
        d.setName(name == null || name.isBlank() ? content.filename() : name.trim());
        d.setDocType(type == null ? DocumentType.SUPPORTING : type);
        d.setCreatedBy(user.username());
        d.setCreatedAt(Instant.now());
        c.getDocuments().add(d);
        documents.saveAndFlush(d);
        DocumentVersion v = appendVersion(d, content, note == null || note.isBlank() ? "Initial version" : note, user);
        c.setUpdatedAt(Instant.now());
        audit.record(c.getId(), user.username(), "DOCUMENT_ADDED",
                "'" + d.getName() + "' (" + d.getDocType().getLabel() + ") v1 sha256=" + v.getSha256());
        return d;
    }

    @Transactional
    public DocumentVersion addVersion(Long caseId, Long documentId, NewContent content, String note, CurrentUser user) {
        CaseFile c = load(caseId);
        requirePermitted(c, "EDIT", user, null);
        validate(content);
        CaseDocument d = document(c, documentId);
        DocumentVersion v = appendVersion(d, content, note, user);
        c.setUpdatedAt(Instant.now());
        audit.record(c.getId(), user.username(), "DOCUMENT_VERSION_ADDED",
                "'" + d.getName() + "' v" + v.getVersionNumber() + " sha256=" + v.getSha256()
                        + (note == null || note.isBlank() ? "" : " note=" + note));
        return v;
    }

    private DocumentVersion appendVersion(CaseDocument d, NewContent content, String note, CurrentUser user) {
        DocumentVersion v = new DocumentVersion();
        v.setDocument(d);
        v.setVersionNumber(d.getCurrentVersion() + 1);
        v.setContent(content.bytes());
        v.setContentType(content.contentType() == null || content.contentType().isBlank()
                ? "application/octet-stream" : content.contentType());
        v.setOriginalFilename(content.filename());
        v.setSizeBytes(content.bytes().length);
        v.setSha256(sha256(content.bytes()));
        v.setChangeNote(note);
        v.setCreatedBy(user.username());
        v.setCreatedAt(Instant.now());
        d.getVersions().add(0, v);
        d.setCurrentVersion(v.getVersionNumber());
        return v;
    }

    private void validate(NewContent content) {
        if (content == null || content.bytes() == null || content.bytes().length == 0) {
            throw new IllegalArgumentException("The document is empty.");
        }
        String fn = content.filename() == null ? "" : content.filename();
        int dot = fn.lastIndexOf('.');
        String ext = dot < 0 ? "" : fn.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!allowedExtensions.contains(ext)) {
            throw new IllegalArgumentException("File type '." + ext + "' is not allowed. Allowed: " + allowedExtensions);
        }
    }

    private static void apply(CaseFile c, CaseForm f) {
        c.setTitle(trim(f.title()));
        c.setDescription(trim(f.description()));
        c.setCategory(trim(f.category()));
        c.setPriority(trim(f.priority()));
        c.setSubjectParty(trim(f.subjectParty()));
        c.setDueDate(f.dueDate());
        c.setFirstApprover(trim(f.firstApprover()));
        c.setSecondApprover(trim(f.secondApprover()));
    }

    // ------------------------------------------------------------------ read / search

    @Transactional(readOnly = true)
    public CaseFile view(Long caseId, CurrentUser user) {
        CaseFile c = load(caseId);
        if (!canView(c, user)) {
            throw new AccessDeniedException("You do not have access to case " + c.getCaseNumber());
        }
        // initialise lazy collections used by the views
        c.getDocuments().forEach(d -> d.getVersions().size());
        c.getApprovals().size();
        return c;
    }

    @Transactional(readOnly = true)
    public DocumentVersion version(Long caseId, Long documentId, int number, CurrentUser user) {
        CaseFile c = view(caseId, user);
        return document(c, documentId).version(number)
                .orElseThrow(() -> new NotFoundException("Version not found"));
    }

    @Transactional(readOnly = true)
    public List<CaseFile> search(SearchCriteria sc, CurrentUser user) {
        Specification<CaseFile> spec = (root, q, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (sc.text() != null && !sc.text().isBlank()) {
                String like = "%" + sc.text().trim().toLowerCase(Locale.ROOT) + "%";
                p.add(cb.or(cb.like(cb.lower(root.get("caseNumber")), like),
                        cb.like(cb.lower(root.get("title")), like),
                        cb.like(cb.lower(root.get("subjectParty")), like)));
            }
            if (sc.status() != null) p.add(cb.equal(root.get("status"), sc.status()));
            if (sc.owner() != null && !sc.owner().isBlank()) p.add(cb.equal(root.get("createdBy"), sc.owner().trim()));
            if (sc.approver() != null && !sc.approver().isBlank()) {
                p.add(cb.or(cb.equal(root.get("firstApprover"), sc.approver().trim()),
                        cb.equal(root.get("secondApprover"), sc.approver().trim())));
            }
            ZoneId zone = ZoneId.systemDefault();
            if (sc.from() != null) p.add(cb.greaterThanOrEqualTo(root.get("createdAt"), sc.from().atStartOfDay(zone).toInstant()));
            if (sc.to() != null) p.add(cb.lessThan(root.get("createdAt"), sc.to().plusDays(1).atStartOfDay(zone).toInstant()));
            if (Boolean.TRUE.equals(sc.archived())) p.add(cb.equal(root.get("status"), CaseStatus.ARCHIVED_CLOSED));
            if (Boolean.FALSE.equals(sc.archived())) p.add(cb.notEqual(root.get("status"), CaseStatus.ARCHIVED_CLOSED));
            return cb.and(p.toArray(Predicate[]::new));
        };
        return cases.findAll(spec, Sort.by(Sort.Direction.DESC, "id")).stream()
                .filter(c -> canView(c, user)).toList();
    }

    /** A row in the work queue: the open jBPM task and its case. */
    public record QueueItem(ProcessGateway.Task task, CaseFile caseFile) {
    }

    /** Role-specific work queue (FR-08), built from the jBPM user tasks the user may work on. */
    @Transactional(readOnly = true)
    public List<QueueItem> workQueue(CurrentUser user) {
        List<QueueItem> items = new ArrayList<>();
        for (ProcessGateway.Task t : process.tasksFor(user)) {
            if (t.caseId() == null) continue;
            cases.findById(t.caseId()).ifPresent(c -> {
                boolean approval = ProcessGateway.FIRST_APPROVAL.equals(t.name()) || ProcessGateway.FINAL_APPROVAL.equals(t.name());
                // named assignee (case creator's choice or Drools routing) narrows the group task to one person
                if (approval && !isBlank(c.getCurrentAssignee()) && !c.getCurrentAssignee().equals(user.username())) return;
                items.add(new QueueItem(t, c));
            });
        }
        items.sort(Comparator.comparing(i -> i.caseFile().getId()));
        return items;
    }

    /** Data visibility by role and assignment (FR-02). Workflow actions are decided by Drools. */
    public boolean canView(CaseFile c, CurrentUser user) {
        if (user.has("USER_ADMIN")) return true;
        if (user.username().equals(c.getCreatedBy())) return true;
        boolean actedOn = c.getApprovals().stream().anyMatch(a -> a.getActor().equals(user.username()));
        if (actedOn) return true;
        if (user.has("FIRST_APPROVER") && c.getSubmissionRound() > 0) return true;
        if (user.has("SECOND_APPROVER")) {
            return c.getStatus() == CaseStatus.PENDING_FINAL_APPROVAL
                    || c.getStatus() == CaseStatus.APPROVED_PENDING_ARCHIVAL
                    || c.getStatus() == CaseStatus.ARCHIVAL_FAILED
                    || c.getStatus() == CaseStatus.ARCHIVED_CLOSED
                    || c.getApprovals().stream().anyMatch(a -> a.getStage() == ApprovalRecord.Stage.FIRST
                    && a.getDecision() == ApprovalRecord.Decision.APPROVED);
        }
        return false;
    }

    /**
     * Which actions the user may perform now - drives the UI buttons. An action needs BOTH the Drools rules
     * to permit it AND an open jBPM task for this user at that step of the process.
     */
    @Transactional(readOnly = true)
    public Map<String, Boolean> allowedActions(CaseFile c, CurrentUser user) {
        Set<String> openTasks = new HashSet<>();
        process.tasksFor(user).stream().filter(t -> c.getProcessInstanceId() != null
                && c.getProcessInstanceId().equals(t.processInstanceId())).forEach(t -> openTasks.add(t.name()));
        boolean draftTask = openTasks.contains(ProcessGateway.PREPARE_DRAFT);
        boolean approvalTask = openTasks.contains(ProcessGateway.FIRST_APPROVAL) || openTasks.contains(ProcessGateway.FINAL_APPROVAL);
        Map<String, Boolean> result = new LinkedHashMap<>();
        for (String action : List.of("EDIT", "SUBMIT", "CANCEL", "APPROVE", "RETURN", "REJECT", "RETRY_ARCHIVE")) {
            boolean taskOk = switch (action) {
                case "EDIT", "SUBMIT", "CANCEL" -> draftTask;
                case "RETRY_ARCHIVE" -> openTasks.contains(ProcessGateway.RESOLVE_ARCHIVAL);
                default -> approvalTask;
            };
            if (!taskOk) {
                result.put(action, false);
                continue;
            }
            // comment-dependent actions: check with a dummy comment so the button shows; the real check runs on submit
            CaseContext ctx = contexts.build(c, action, user, "RETURN".equals(action) || "REJECT".equals(action) ? "x" : null);
            if ("SUBMIT".equals(action)) {
                // show the button whenever the transition is legal; missing data is reported when pressed
                ctx.setMandatoryMetadataComplete(true);
                ctx.setRequiredDocumentsPresent(true);
            }
            result.put(action, rules.evaluate(ctx).isPermitted());
        }
        return result;
    }

    /** Current BPMN step(s) of the case, for display. */
    public List<String> currentSteps(CaseFile c) {
        return process.activeNodeNames(c.getProcessInstanceId());
    }

    // ------------------------------------------------------------------ helpers

    void flush() {
        cases.flush();
    }

    CaseFile load(Long id) {
        return cases.findById(id).orElseThrow(() -> new NotFoundException("Case " + id + " not found"));
    }

    void requirePermitted(CaseFile c, String action, CurrentUser user, String comment) {
        CaseContext ctx = rules.evaluate(contexts.build(c, action, user, comment));
        if (!ctx.isPermitted()) {
            audit.recordIndependent(c.getId(), user.username(), "ACTION_DENIED",
                    action + " denied by rules: " + String.join(" ", ctx.getReasons()));
            throw new WorkflowDeniedException(action, ctx.getReasons());
        }
    }

    private static CaseDocument document(CaseFile c, Long documentId) {
        return c.getDocuments().stream().filter(d -> d.getId().equals(documentId)).findFirst()
                .orElseThrow(() -> new NotFoundException("Document not found in this case folder"));
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String sha256(String s) {
        return sha256(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
