package com.example.caseapp.audit;

import jakarta.persistence.*;

import java.time.Instant;

/** Append-only audit entry (FR-10). No update/delete paths exist in the application. */
@Entity
@Table(name = "audit_records", indexes = @Index(columnList = "caseId"))
public class AuditRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long caseId;

    @Column(nullable = false, length = 60)
    private String actor;

    @Column(nullable = false, length = 60)
    private String action;

    @Column(length = 4000)
    private String details;

    @Column(nullable = false)
    private Instant timestamp;

    protected AuditRecord() {
    }

    public AuditRecord(Long caseId, String actor, String action, String details) {
        this.caseId = caseId;
        this.actor = actor;
        this.action = action;
        this.details = details;
        this.timestamp = Instant.now();
    }

    public Long getId() { return id; }
    public Long getCaseId() { return caseId; }
    public String getActor() { return actor; }
    public String getAction() { return action; }
    public String getDetails() { return details; }
    public Instant getTimestamp() { return timestamp; }
}
