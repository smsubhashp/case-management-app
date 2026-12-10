package com.example.caseapp.archive;

public class ArchiveException extends Exception {

    private final boolean retryable;

    public ArchiveException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
