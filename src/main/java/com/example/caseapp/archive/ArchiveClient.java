package com.example.caseapp.archive;

/**
 * Port to the external archival system. Implementations must honour the
 * idempotency key so that retries never create duplicate archive records.
 */
public interface ArchiveClient {

    ArchiveResponse submit(ArchiveRequest request) throws ArchiveException;
}
