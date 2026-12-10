package com.example.caseapp.archive;

import java.util.List;
import java.util.Map;

/** Payload sent to the third-party archive (BRD section 10). */
public record ArchiveRequest(String idempotencyKey, String caseNumber, Map<String, String> metadata,
                             List<ArchiveDocument> documents) {

    public record ArchiveDocument(Long documentId, String name, String type, int version, String filename,
                                  String contentType, String sha256, byte[] content) {
    }
}
