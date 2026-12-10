package com.example.caseapp.archive;

import java.time.Instant;

public record ArchiveResponse(String archiveReference, Instant confirmedAt, boolean duplicate) {
}
