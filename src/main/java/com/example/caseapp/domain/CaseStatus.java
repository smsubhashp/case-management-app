package com.example.caseapp.domain;

/** Case status model (BRD section 7). */
public enum CaseStatus {
    DRAFT("Draft", "Administrator is preparing the case."),
    PENDING_FIRST_APPROVAL("Pending First Approval", "Submitted and awaiting the First Approver."),
    RETURNED_FOR_CHANGES("Returned for Changes", "Sent back for correction."),
    PENDING_FINAL_APPROVAL("Pending Final Approval", "First Approver approved; awaiting the Second Approver."),
    REJECTED("Rejected", "Rejected according to configured workflow rules."),
    APPROVED_PENDING_ARCHIVAL("Approved – Pending Archival", "Final approval complete; archival pending or in progress."),
    ARCHIVAL_FAILED("Archival Failed", "Archival failed and needs retry or intervention."),
    ARCHIVED_CLOSED("Archived / Closed", "External archive confirmed successful archival."),
    CANCELLED("Cancelled", "Cancelled by an authorized user under applicable rules.");

    private final String label;
    private final String description;

    CaseStatus(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String getLabel() { return label; }
    public String getDescription() { return description; }

    public boolean isTerminal() {
        return this == REJECTED || this == ARCHIVED_CLOSED || this == CANCELLED;
    }

    /** Position in the sequential workflow (0 draft … 4 closed); -1 for rejected / cancelled. */
    public int stage() {
        return switch (this) {
            case DRAFT, RETURNED_FOR_CHANGES -> 0;
            case PENDING_FIRST_APPROVAL -> 1;
            case PENDING_FINAL_APPROVAL -> 2;
            case APPROVED_PENDING_ARCHIVAL, ARCHIVAL_FAILED -> 3;
            case ARCHIVED_CLOSED -> 5;
            case REJECTED, CANCELLED -> -1;
        };
    }

    public String cssClass() {
        return switch (this) {
            case DRAFT, RETURNED_FOR_CHANGES -> "st-draft";
            case PENDING_FIRST_APPROVAL, PENDING_FINAL_APPROVAL -> "st-pending";
            case APPROVED_PENDING_ARCHIVAL -> "st-approved";
            case ARCHIVED_CLOSED -> "st-closed";
            case REJECTED, ARCHIVAL_FAILED, CANCELLED -> "st-bad";
        };
    }
}
