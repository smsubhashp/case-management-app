package com.example.caseapp.service;

import java.util.List;

/** Thrown when the Drools rules (default-deny) do not permit an action. */
public class WorkflowDeniedException extends RuntimeException {

    private final List<String> reasons;

    public WorkflowDeniedException(String action, List<String> reasons) {
        super("Action " + action + " not permitted: " + String.join(" ", reasons));
        this.reasons = List.copyOf(reasons);
    }

    public List<String> getReasons() {
        return reasons;
    }
}
