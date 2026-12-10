package com.example.caseapp.process;

import com.example.caseapp.archive.ArchivalService;
import com.example.caseapp.audit.AuditService;
import com.example.caseapp.domain.ApprovalRecord;
import com.example.caseapp.domain.CaseFile;
import com.example.caseapp.domain.CaseStatus;
import com.example.caseapp.repo.CaseFileRepository;
import com.example.caseapp.rules.CaseContext;
import com.example.caseapp.security.CurrentUser;
import com.example.caseapp.service.CaseContextFactory;
import com.example.caseapp.service.NotFoundException;
import com.example.caseapp.service.NotificationService;
import com.example.caseapp.service.RuleEngineService;
import com.example.caseapp.user.Role;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Implementation of the BPMN service tasks in {@code case-approval.bpmn}. Each method is referenced by
 * name from the process ({@code operationRef}); Kogito generates a work-item handler that calls this bean.
 * The process - not the UI - moves the case between statuses (BRD section 7).
 * <p>
 * Methods must not throw for business reasons (that would put the process instance in error);
 * they return an outcome the process gateways branch on instead.
 */
@Component
public class CaseProcessService {

    // Field injection: the Kogito-generated work-item handlers require a public no-arg constructor.
    @Autowired private CaseFileRepository cases;
    @Autowired private RuleEngineService rules;
    @Autowired private CaseContextFactory contexts;
    @Autowired private AuditService audit;
    @Autowired private NotificationService notifications;
    @Autowired private ArchivalService archival;

    /** "Create case folder" */
    @Transactional
    public String initialise(Long caseId) {
        CaseFile c = load(caseId);
        audit.record(c.getId(), "workflow", "PROCESS_STARTED",
                "BPMN process '" + ProcessGateway.PROCESS_ID + "' started; case folder " + c.getFolderPath() + " ready");
        return "ok";
    }

    /** "Validate submission (Drools)" - business rule task. */
    @Transactional
    public Boolean validateSubmission(Long caseId) {
        CaseFile c = load(caseId);
        CaseContext ctx = rules.evaluate(contexts.build(c, "VALIDATE_SUBMISSION", CurrentUser.system(), null));
        audit.record(c.getId(), "workflow", "SUBMISSION_VALIDATED",
                (ctx.isPermitted() ? "Valid" : "Invalid: " + String.join(" ", ctx.getReasons())) + " | rules: " + ctx.getFiredRules());
        if (!ctx.isPermitted()) {
            notifications.notify(c.getCreatedBy(), c.getId(), c.getCaseNumber() + " failed validation: " + String.join(" ", ctx.getReasons()));
        }
        return ctx.isPermitted();
    }

    /** "Route to First Approver" */
    @Transactional
    public String markPendingFirstApproval(Long caseId) {
        CaseFile c = load(caseId);
        c.setSubmissionRound(c.getSubmissionRound() + 1);
        String assignee = route(c, "ROUTE_FIRST_APPROVER", c.getFirstApprover());
        setStatus(c, CaseStatus.PENDING_FIRST_APPROVAL, "round " + c.getSubmissionRound() + ", versions ["
                + CaseContextFactory.snapshot(c) + "], assignee " + (assignee == null ? "any First Approver" : assignee));
        notifications.notifyAssigneeOrRole(assignee, Role.FIRST_APPROVER, c.getId(),
                c.getCaseNumber() + " '" + c.getTitle() + "' is waiting for your first approval.");
        return "ok";
    }

    /** "Route to Final Approver" */
    @Transactional
    public String markPendingFinalApproval(Long caseId) {
        CaseFile c = load(caseId);
        String assignee = route(c, "ROUTE_FINAL_APPROVER", c.getSecondApprover());
        setStatus(c, CaseStatus.PENDING_FINAL_APPROVAL, "assignee " + (assignee == null ? "any Second Approver" : assignee));
        notifications.notifyAssigneeOrRole(assignee, Role.SECOND_APPROVER, c.getId(),
                c.getCaseNumber() + " '" + c.getTitle() + "' is waiting for your final approval.");
        notifications.notify(c.getCreatedBy(), c.getId(), c.getCaseNumber() + " passed first approval and is with the final approver.");
        return "ok";
    }

    /** "Return for changes" */
    @Transactional
    public String markReturned(Long caseId) {
        CaseFile c = load(caseId);
        String comment = lastDecision(c);
        c.setCurrentAssignee(null);
        setStatus(c, CaseStatus.RETURNED_FOR_CHANGES, comment);
        notifications.notify(c.getCreatedBy(), c.getId(), c.getCaseNumber() + " was returned for changes: " + comment);
        return "ok";
    }

    /** "Reject case" */
    @Transactional
    public String markRejected(Long caseId) {
        CaseFile c = load(caseId);
        String comment = lastDecision(c);
        c.setCurrentAssignee(null);
        setStatus(c, CaseStatus.REJECTED, comment);
        notifications.notify(c.getCreatedBy(), c.getId(), c.getCaseNumber() + " was rejected: " + comment);
        return "ok";
    }

    /** "Cancel case" */
    @Transactional
    public String markCancelled(Long caseId) {
        CaseFile c = load(caseId);
        setStatus(c, CaseStatus.CANCELLED, "cancelled by the case creator");
        return "ok";
    }

    /** "Lock approved versions" */
    @Transactional
    public String lockApprovedVersions(Long caseId) {
        CaseFile c = load(caseId);
        c.setLocked(true);
        c.setCurrentAssignee(null);
        setStatus(c, CaseStatus.APPROVED_PENDING_ARCHIVAL, "approved versions locked: [" + CaseContextFactory.snapshot(c) + "]");
        notifications.notify(c.getCreatedBy(), c.getId(), c.getCaseNumber() + " received final approval and is being archived.");
        return "ok";
    }

    /** "Archive documents" - returns SUCCESS, RETRY or ESCALATE for the gateway. */
    public String archiveDocuments(Long caseId) {
        return archival.archiveOnce(caseId);
    }

    /** "Mark case archived" */
    @Transactional
    public String markArchived(Long caseId) {
        CaseFile c = load(caseId);
        CaseContext ctx = contexts.build(c, "COMPLETE_ARCHIVE", CurrentUser.system(), null);
        ctx.setArchiveConfirmed(c.getArchiveReference() != null);
        rules.evaluate(ctx);
        if (!ctx.isPermitted()) {
            audit.record(c.getId(), "workflow", "ARCHIVE_CLOSE_BLOCKED", String.join(" ", ctx.getReasons()));
            return "blocked";
        }
        setStatus(c, CaseStatus.ARCHIVED_CLOSED, "archive reference " + c.getArchiveReference());
        Set<String> recipients = new LinkedHashSet<>();
        recipients.add(c.getCreatedBy());
        c.getApprovals().forEach(a -> recipients.add(a.getActor()));
        notifications.notifyAll(recipients, c.getId(),
                c.getCaseNumber() + " archived successfully (ref " + c.getArchiveReference() + ") and closed.");
        return "ok";
    }

    // ------------------------------------------------------------------

    /** Named approver chosen on the case wins; otherwise the Drools routing decision; otherwise the role group. */
    private String route(CaseFile c, String action, String named) {
        String assignee = named == null || named.isBlank() ? null : named;
        String source = "named on case";
        if (assignee == null) {
            CaseContext ctx = rules.evaluate(contexts.build(c, action, CurrentUser.system(), null));
            assignee = ctx.getRecommendedAssignee();
            source = assignee == null ? "group queue" : "Drools routing " + ctx.getFiredRules();
        }
        c.setCurrentAssignee(assignee);
        audit.record(c.getId(), "workflow", action, "assignee=" + (assignee == null ? "(role group)" : assignee) + " via " + source);
        return assignee;
    }

    private void setStatus(CaseFile c, CaseStatus to, String details) {
        CaseStatus from = c.getStatus();
        c.setStatus(to);
        c.setUpdatedAt(Instant.now());
        audit.record(c.getId(), "workflow", "STATUS_CHANGED", from.getLabel() + " → " + to.getLabel() + ". " + details);
    }

    private static String lastDecision(CaseFile c) {
        return c.getApprovals().stream().max(Comparator.comparing(ApprovalRecord::getDecidedAt))
                .map(a -> a.getActor() + ": " + (a.getComment() == null ? "" : a.getComment())).orElse("");
    }

    private CaseFile load(Long id) {
        CaseFile c = cases.findById(id).orElseThrow(() -> new NotFoundException("Case " + id + " not found"));
        c.getDocuments().forEach(d -> d.getVersions().size());
        c.getApprovals().size();
        return c;
    }
}
