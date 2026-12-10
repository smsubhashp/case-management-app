package com.example.caseapp.domain;

import jakarta.persistence.*;

import java.time.Instant;

/** Approval decision bound to the exact document versions reviewed (BR-03, FR-11). */
@Entity
@Table(name = "approval_records")
public class ApprovalRecord {

    public enum Stage { FIRST, SECOND }

    public enum Decision { APPROVED, RETURNED, REJECTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "case_id")
    private CaseFile caseFile;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Stage stage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Decision decision;

    @Column(nullable = false, length = 60)
    private String actor;

    @Column(length = 2000)
    private String comment;

    /** Snapshot such as "12:v2,13:v1". */
    @Column(nullable = false, length = 2000)
    private String reviewedVersions;

    /** Submission round; a resubmission starts a new round and invalidates earlier approvals. */
    private int round;

    @Column(nullable = false)
    private Instant decidedAt;

    public Long getId() { return id; }
    public CaseFile getCaseFile() { return caseFile; }
    public void setCaseFile(CaseFile caseFile) { this.caseFile = caseFile; }
    public Stage getStage() { return stage; }
    public void setStage(Stage stage) { this.stage = stage; }
    public Decision getDecision() { return decision; }
    public void setDecision(Decision decision) { this.decision = decision; }
    public String getActor() { return actor; }
    public void setActor(String actor) { this.actor = actor; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public String getReviewedVersions() { return reviewedVersions; }
    public void setReviewedVersions(String reviewedVersions) { this.reviewedVersions = reviewedVersions; }
    public int getRound() { return round; }
    public void setRound(int round) { this.round = round; }
    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant decidedAt) { this.decidedAt = decidedAt; }
}
