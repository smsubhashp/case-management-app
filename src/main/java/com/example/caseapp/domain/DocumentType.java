package com.example.caseapp.domain;

public enum DocumentType {
    PRIMARY_DRAFT("Primary Draft"),
    SUPPORTING("Supporting Document");

    private final String label;

    DocumentType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
