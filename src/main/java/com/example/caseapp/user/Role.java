package com.example.caseapp.user;

/** Application roles (BRD section 4). Stored in users.csv without the ROLE_ prefix. */
public enum Role {
    CASE_ADMIN("Administrator / Case Creator"),
    FIRST_APPROVER("First Approver"),
    SECOND_APPROVER("Second / Final Approver"),
    USER_ADMIN("User Maintenance Administrator");

    private final String label;

    Role(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public String authority() {
        return "ROLE_" + name();
    }
}
