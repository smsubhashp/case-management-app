package com.example.caseapp.service;

import com.example.caseapp.archive.ArchivalService;
import com.example.caseapp.audit.AuditService;
import com.example.caseapp.domain.ApprovalRecord;
import com.example.caseapp.domain.CaseFile;
import com.example.caseapp.domain.CaseStatus;
import com.example.caseapp.process.ProcessGateway;
import com.example.caseapp.rules.CaseContext;
import com.example.caseapp.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * User actions on a case. Each action is
 * <ol>
 *   <li>checked by the Drools rules (default-deny) - nothing happens if denied,</li>
 *   <li>recorded (decision, user, time, comment, exact versions reviewed, audit),</li>
 *   <li>handed to the jBPM process by completing the user's open task; the BPMN process then routes the case
 *       and changes its status through the service tasks in {@code CaseProcessService}.</li>
 * </ol>
 */
@Service
public class WorkflowService {

    /** Result of an action: warnings raised by rules that did not stop it. */
    public record Outcome(List<String> warnings) {
    }

    private final CaseService caseService;
    private final RuleEngineService rules;
    private final CaseContextFactory contexts;
    private final AuditService audit;
    private final ProcessGateway process;
    private final ArchivalService archival;

    public WorkflowService(CaseService caseService, RuleEngineService rules, CaseContextFactory contexts,
                           AuditService audit, ProcessGateway process, ArchivalService archival) {
        this.caseService = caseService;
        this.rules = rules;
        this.contexts = contexts;
        this.audit = audit;
        this.process = process;
        this.archival = archival;
    }

    @Transactional
    public Outcome submit(Long caseId, CurrentUser user) {
        CaseFile c = caseService.load(caseId);
        CaseContext ctx = decide(c, "SUBMIT", user, null);
        audit.record(c.getId(), user.username(), "SUBMIT",
                (c.getStatus() == CaseStatus.RETURNED_FOR_CHANGES ? "Resubmitted" : "Submitted") + " with versions ["
                        + CaseContextFactory.snapshot(c) + "] | rules: " + ctx.getFiredRules());
        process.complete(c, ProcessGateway.PREPARE_DRAFT, user, "SUBMIT");
        return new Outcome(ctx.getWarnings());
    }

    @Transactional
    public Outcome cancel(Long caseId, String comment, CurrentUser user) {
        CaseFile c = caseService.load(caseId);
        CaseContext ctx = decide(c, "CANCEL", user, comment);
        audit.record(c.getId(), user.username(), "CANCEL", "Cancel requested" + suffix(comment));
        process.complete(c, ProcessGateway.PREPARE_DRAFT, user, "CANCEL");
        return new Outcome(ctx.getWarnings());
    }

    @Transactional
    public Outcome approve(Long caseId, String comment, CurrentUser user) {
        return decision(caseId, "APPROVE", ApprovalRecord.Decision.APPROVED, comment, user);
    }

    @Transactional
    public Outcome returnForChanges(Long caseId, String comment, CurrentUser user) {
        return decision(caseId, "RETURN", ApprovalRecord.Decision.RETURNED, comment, user);
    }

    @Transactional
    public Outcome reject(Long caseId, String comment, CurrentUser user) {
        return decision(caseId, "REJECT", ApprovalRecord.Decision.REJECTED, comment, user);
    }

    /** Completes the "Resolve archival failure" task; the process goes back to "Archive documents". */
    @Transactional
    public Outcome retryArchive(Long caseId, CurrentUser user) {
        CaseFile c = caseService.load(caseId);
        CaseContext ctx = decide(c, "RETRY_ARCHIVE", user, null);
        archival.resetForManualRetry(caseId, user.username());
        process.complete(c, ProcessGateway.RESOLVE_ARCHIVAL, user, "RETRY");
        return new Outcome(ctx.getWarnings());
    }

    // ------------------------------------------------------------------

    private Outcome decision(Long caseId, String action, ApprovalRecord.Decision decision, String comment, CurrentUser user) {
        CaseFile c = caseService.load(caseId);
        boolean finalStage = c.getStatus() == CaseStatus.PENDING_FINAL_APPROVAL;
        CaseContext ctx = decide(c, action, user, comment);
        ApprovalRecord a = new ApprovalRecord();
        a.setCaseFile(c);
        a.setStage(finalStage ? ApprovalRecord.Stage.SECOND : ApprovalRecord.Stage.FIRST);
        a.setDecision(decision);
        a.setActor(user.username());
        a.setComment(comment == null || comment.isBlank() ? null : comment.trim());
        a.setReviewedVersions(CaseContextFactory.snapshot(c));
        a.setRound(c.getSubmissionRound());
        a.setDecidedAt(Instant.now());
        c.getApprovals().add(a);
        audit.record(c.getId(), user.username(), action, (finalStage ? "Final" : "First") + " approver decision "
                + decision + " on versions [" + a.getReviewedVersions() + "]" + suffix(comment) + " | rules: " + ctx.getFiredRules());
        caseService.flush();
        process.complete(c, finalStage ? ProcessGateway.FINAL_APPROVAL : ProcessGateway.FIRST_APPROVAL, user, action);
        return new Outcome(ctx.getWarnings());
    }

    private CaseContext decide(CaseFile c, String action, CurrentUser user, String comment) {
        CaseContext ctx = rules.evaluate(contexts.build(c, action, user, comment));
        if (!ctx.isPermitted()) {
            audit.recordIndependent(c.getId(), user.username(), "ACTION_DENIED",
                    action + " denied by rules: " + String.join(" ", ctx.getReasons()));
            throw new WorkflowDeniedException(action, ctx.getReasons());
        }
        return ctx;
    }

    private static String suffix(String comment) {
        return comment == null || comment.isBlank() ? "" : ". Comment: " + comment.trim();
    }
}
