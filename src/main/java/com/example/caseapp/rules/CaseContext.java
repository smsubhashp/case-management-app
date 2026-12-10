package com.example.caseapp.rules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Fact evaluated by the Drools rules. The calling service applies
 * <b>default-deny</b>: an action is permitted only when at least one rule called
 * {@link #allow(String)} and no rule called {@link #block(String)}.
 */
public class CaseContext {

    // --- request ---
    private String action;
    private String actorId;
    private Set<String> actorRoles = new HashSet<>();

    // --- case state ---
    private String caseNumber;
    private String status;
    private String creatorId;
    private String assignedApproverId;
    private String firstApproverId;
    private boolean locked;
    private boolean mandatoryMetadataComplete;
    private boolean requiredDocumentsPresent;
    private boolean finalApprovalComplete;
    private boolean approvedVersionsMatchCurrent = true;
    private boolean commentPresent;
    private boolean archiveConfirmed;
    private boolean allowSelfApproval;

    /** Extra case data for rules: category, priority, subjectParty, title, documentCount, ... */
    private Map<String, Object> attributes = new HashMap<>();

    // --- outcome ---
    private boolean allowed;
    private String nextStatus;
    private String recommendedAssignee;
    private final List<String> reasons = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private final List<String> firedRules = new ArrayList<>();

    /** Non-blocking message shown to the user. */
    public void warn(String message) {
        if (!warnings.contains(message)) {
            warnings.add(message);
        }
    }

    /** Routing decision used by ROUTE_FIRST_APPROVER / ROUTE_FINAL_APPROVER. */
    public void assignTo(String username) {
        this.recommendedAssignee = username;
    }

    public Object attr(String key) {
        return attributes.get(key);
    }

    public void allow(String nextStatus) {
        this.allowed = true;
        if (nextStatus != null) {
            this.nextStatus = nextStatus;
        }
    }

    public void block(String reason) {
        if (!reasons.contains(reason)) {
            reasons.add(reason);
        }
    }

    public void fired(String ruleName) {
        firedRules.add(ruleName);
    }

    public boolean isPermitted() {
        return allowed && reasons.isEmpty();
    }

    public boolean hasRole(String role) {
        return actorRoles.contains(role);
    }

    // --- getters / setters ---
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getActorId() { return actorId; }
    public void setActorId(String actorId) { this.actorId = actorId; }
    public Set<String> getActorRoles() { return actorRoles; }
    public void setActorRoles(Set<String> actorRoles) { this.actorRoles = actorRoles; }
    public String getCaseNumber() { return caseNumber; }
    public void setCaseNumber(String caseNumber) { this.caseNumber = caseNumber; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCreatorId() { return creatorId; }
    public void setCreatorId(String creatorId) { this.creatorId = creatorId; }
    public String getAssignedApproverId() { return assignedApproverId; }
    public void setAssignedApproverId(String assignedApproverId) { this.assignedApproverId = assignedApproverId; }
    public String getFirstApproverId() { return firstApproverId; }
    public void setFirstApproverId(String firstApproverId) { this.firstApproverId = firstApproverId; }
    public boolean isLocked() { return locked; }
    public void setLocked(boolean locked) { this.locked = locked; }
    public boolean isMandatoryMetadataComplete() { return mandatoryMetadataComplete; }
    public void setMandatoryMetadataComplete(boolean v) { this.mandatoryMetadataComplete = v; }
    public boolean isRequiredDocumentsPresent() { return requiredDocumentsPresent; }
    public void setRequiredDocumentsPresent(boolean v) { this.requiredDocumentsPresent = v; }
    public boolean isFinalApprovalComplete() { return finalApprovalComplete; }
    public void setFinalApprovalComplete(boolean v) { this.finalApprovalComplete = v; }
    public boolean isApprovedVersionsMatchCurrent() { return approvedVersionsMatchCurrent; }
    public void setApprovedVersionsMatchCurrent(boolean v) { this.approvedVersionsMatchCurrent = v; }
    public boolean isCommentPresent() { return commentPresent; }
    public void setCommentPresent(boolean commentPresent) { this.commentPresent = commentPresent; }
    public boolean isArchiveConfirmed() { return archiveConfirmed; }
    public void setArchiveConfirmed(boolean archiveConfirmed) { this.archiveConfirmed = archiveConfirmed; }
    public boolean isAllowSelfApproval() { return allowSelfApproval; }
    public void setAllowSelfApproval(boolean allowSelfApproval) { this.allowSelfApproval = allowSelfApproval; }
    public boolean isAllowed() { return allowed; }
    public String getNextStatus() { return nextStatus; }
    public List<String> getReasons() { return reasons; }
    public List<String> getFiredRules() { return firedRules; }
    public List<String> getWarnings() { return warnings; }
    public String getRecommendedAssignee() { return recommendedAssignee; }
    public Map<String, Object> getAttributes() { return attributes; }
    public void setAttributes(Map<String, Object> attributes) { this.attributes = attributes; }

    @Override
    public String toString() {
        return "CaseContext{" + action + " by " + actorId + " on " + caseNumber + " [" + status + "] -> allowed="
                + allowed + ", next=" + nextStatus + ", reasons=" + reasons + "}";
    }
}
