package com.example.caseapp.service;

import com.example.caseapp.domain.ApprovalRecord;
import com.example.caseapp.domain.CaseDocument;
import com.example.caseapp.domain.CaseFile;
import com.example.caseapp.domain.CaseStatus;
import com.example.caseapp.domain.DocumentType;
import com.example.caseapp.rules.CaseContext;
import com.example.caseapp.security.CurrentUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/** Builds the Drools fact for an action from the persisted case state. */
@Component
public class CaseContextFactory {

    private final boolean allowSelfApproval;

    public CaseContextFactory(@Value("${app.workflow.allow-self-approval:false}") boolean allowSelfApproval) {
        this.allowSelfApproval = allowSelfApproval;
    }

    public CaseContext build(CaseFile c, String action, CurrentUser user, String comment) {
        CaseContext ctx = new CaseContext();
        ctx.setAction(action);
        ctx.setActorId(user.username());
        ctx.setActorRoles(new HashSet<>(user.roles()));
        ctx.setCaseNumber(c.getCaseNumber());
        ctx.setStatus(c.getStatus().name());
        ctx.setCreatorId(c.getCreatedBy());
        ctx.setLocked(c.isLocked());
        ctx.setMandatoryMetadataComplete(c.isMandatoryMetadataComplete());
        ctx.setRequiredDocumentsPresent(c.hasPrimaryDraft());
        ctx.setCommentPresent(comment != null && !comment.isBlank());
        ctx.setAllowSelfApproval(allowSelfApproval);

        if (c.getStatus() == CaseStatus.PENDING_FIRST_APPROVAL || c.getStatus() == CaseStatus.PENDING_FINAL_APPROVAL) {
            ctx.setAssignedApproverId(blankToNull(c.getCurrentAssignee()));
        }

        Optional<ApprovalRecord> first = currentRoundApproval(c, ApprovalRecord.Stage.FIRST);
        Optional<ApprovalRecord> second = currentRoundApproval(c, ApprovalRecord.Stage.SECOND);
        first.ifPresent(a -> ctx.setFirstApproverId(a.getActor()));
        ctx.setFinalApprovalComplete(second.isPresent());

        String current = snapshot(c);
        if ("APPROVE".equals(action) && c.getStatus() == CaseStatus.PENDING_FINAL_APPROVAL) {
            ctx.setApprovedVersionsMatchCurrent(first.map(a -> a.getReviewedVersions().equals(current)).orElse(false));
        } else if ("ARCHIVE".equals(action) || "COMPLETE_ARCHIVE".equals(action)) {
            ctx.setApprovedVersionsMatchCurrent(second.map(a -> a.getReviewedVersions().equals(current)).orElse(false));
        }
        ctx.setAttributes(attributes(c));
        return ctx;
    }

    /** Case data exposed to DRL authors as attributes["key"]. Add keys here to make them available to rules. */
    static Map<String, Object> attributes(CaseFile c) {
        Map<String, Object> a = new HashMap<>();
        a.put("title", c.getTitle());
        a.put("category", c.getCategory());
        a.put("priority", c.getPriority());
        a.put("subjectParty", c.getSubjectParty());
        a.put("description", c.getDescription());
        a.put("createdBy", c.getCreatedBy());
        a.put("submissionRound", c.getSubmissionRound());
        a.put("namedFirstApprover", c.getFirstApprover());
        a.put("namedFinalApprover", c.getSecondApprover());
        a.put("documentCount", (int) c.getDocuments().stream().filter(d -> d.getCurrentVersion() > 0).count());
        a.put("primaryDraftCount", (int) c.getDocuments().stream().filter(d -> d.getDocType() == DocumentType.PRIMARY_DRAFT).count());
        a.put("supportingDocumentCount", (int) c.getDocuments().stream().filter(d -> d.getDocType() == DocumentType.SUPPORTING).count());
        a.put("totalSizeBytes", c.getDocuments().stream().flatMap(d -> d.current().stream()).mapToLong(v -> v.getSizeBytes()).sum());
        a.put("dueDate", c.getDueDate());
        a.put("daysUntilDue", c.getDueDate() == null ? null : (int) ChronoUnit.DAYS.between(LocalDate.now(), c.getDueDate()));
        return a;
    }

    /** Latest APPROVED decision of the given stage in the current submission round. */
    public static Optional<ApprovalRecord> currentRoundApproval(CaseFile c, ApprovalRecord.Stage stage) {
        return c.getApprovals().stream()
                .filter(a -> a.getRound() == c.getSubmissionRound())
                .filter(a -> a.getStage() == stage && a.getDecision() == ApprovalRecord.Decision.APPROVED)
                .max(Comparator.comparing(ApprovalRecord::getDecidedAt));
    }

    /** Exact versions of every document in the folder, e.g. "12:v2,13:v1". */
    public static String snapshot(CaseFile c) {
        return c.getDocuments().stream()
                .filter(d -> d.getCurrentVersion() > 0)
                .sorted(Comparator.comparing(CaseDocument::getId))
                .map(CaseDocument::versionKey)
                .collect(Collectors.joining(","));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
