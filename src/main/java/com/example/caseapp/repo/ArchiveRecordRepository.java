package com.example.caseapp.repo;

import com.example.caseapp.domain.ArchiveRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ArchiveRecordRepository extends JpaRepository<ArchiveRecord, Long> {

    Optional<ArchiveRecord> findByIdempotencyKey(String idempotencyKey);

    List<ArchiveRecord> findByCaseIdOrderByIdDesc(Long caseId);

    List<ArchiveRecord> findByStatusAndNextAttemptAtBefore(ArchiveRecord.Status status, Instant before);
}
