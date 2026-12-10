package com.example.caseapp.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger("AUDIT");

    private final AuditRecordRepository repo;

    public AuditService(AuditRecordRepository repo) {
        this.repo = repo;
    }

    /** Joins the caller's transaction so audit and business change commit (or roll back) together. */
    @Transactional(propagation = Propagation.REQUIRED)
    public void record(Long caseId, String actor, String action, String details) {
        repo.save(new AuditRecord(caseId, actor, action, details));
        log.info("case={} actor={} action={} {}", caseId, actor, action, details);
    }

    /** Separate transaction: used for denied actions so the record survives the rollback. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(Long caseId, String actor, String action, String details) {
        record(caseId, actor, action, details);
    }

    @Transactional(readOnly = true)
    public List<AuditRecord> forCase(Long caseId) {
        return repo.findByCaseIdOrderByTimestampAsc(caseId);
    }

    @Transactional(readOnly = true)
    public List<AuditRecord> latest(int max) {
        return repo.findAllByOrderByTimestampDesc(PageRequest.of(0, max));
    }
}
