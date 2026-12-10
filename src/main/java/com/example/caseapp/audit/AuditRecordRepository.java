package com.example.caseapp.audit;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuditRecordRepository extends JpaRepository<AuditRecord, Long> {

    List<AuditRecord> findByCaseIdOrderByTimestampAsc(Long caseId);

    List<AuditRecord> findAllByOrderByTimestampDesc(Pageable pageable);
}
