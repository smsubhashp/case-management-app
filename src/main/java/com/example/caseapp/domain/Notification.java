package com.example.caseapp.domain;

import jakarta.persistence.*;

import java.time.Instant;

/** In-app notification (FR-09). */
@Entity
@Table(name = "notifications", indexes = @Index(columnList = "recipient,readFlag"))
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 60)
    private String recipient;

    @Column(nullable = false, length = 500)
    private String message;

    private Long caseId;

    private boolean readFlag;

    @Column(nullable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public String getRecipient() { return recipient; }
    public void setRecipient(String recipient) { this.recipient = recipient; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public Long getCaseId() { return caseId; }
    public void setCaseId(Long caseId) { this.caseId = caseId; }
    public boolean isReadFlag() { return readFlag; }
    public void setReadFlag(boolean readFlag) { this.readFlag = readFlag; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
