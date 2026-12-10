package com.example.caseapp.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** A case and its dedicated logical folder (FR-03, FR-04). */
@Entity
@Table(name = "cases")
public class CaseFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String caseNumber;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(length = 4000)
    private String description;

    @Column(length = 60)
    private String category;

    @Column(length = 20)
    private String priority;

    @Column(length = 200)
    private String subjectParty;

    private LocalDate dueDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private CaseStatus status = CaseStatus.DRAFT;

    @Column(nullable = false, length = 60)
    private String createdBy;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant updatedAt;

    /** Optional named assignees; when empty any user with the stage role may act. */
    @Column(length = 60)
    private String firstApprover;

    @Column(length = 60)
    private String secondApprover;

    @Column(nullable = false, length = 200)
    private String folderPath;

    /** Set on final approval: approved content can no longer change (FR-11). */
    private boolean locked;

    @Column(length = 120)
    private String archiveReference;

    private Instant archivedAt;

    /** jBPM (Kogito) process instance driving this case. */
    @Column(length = 64)
    private String processInstanceId;

    /** Effective assignee of the current approval stage (named approver or Drools routing decision). */
    @Column(length = 60)
    private String currentAssignee;

    /** Incremented on every submission; approvals from earlier rounds no longer count. */
    private int submissionRound;

    @Version
    private long version;

    @OneToMany(mappedBy = "caseFile", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<CaseDocument> documents = new ArrayList<>();

    @OneToMany(mappedBy = "caseFile", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("decidedAt ASC")
    private List<ApprovalRecord> approvals = new ArrayList<>();

    public boolean isMandatoryMetadataComplete() {
        return notBlank(title) && notBlank(category) && notBlank(priority) && notBlank(subjectParty);
    }

    public boolean hasPrimaryDraft() {
        return documents.stream().anyMatch(d -> d.getDocType() == DocumentType.PRIMARY_DRAFT && d.getCurrentVersion() > 0);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    // --- getters / setters ---
    public Long getId() { return id; }
    public String getCaseNumber() { return caseNumber; }
    public void setCaseNumber(String caseNumber) { this.caseNumber = caseNumber; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public String getSubjectParty() { return subjectParty; }
    public void setSubjectParty(String subjectParty) { this.subjectParty = subjectParty; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
    public CaseStatus getStatus() { return status; }
    public void setStatus(CaseStatus status) { this.status = status; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public String getFirstApprover() { return firstApprover; }
    public void setFirstApprover(String firstApprover) { this.firstApprover = firstApprover; }
    public String getSecondApprover() { return secondApprover; }
    public void setSecondApprover(String secondApprover) { this.secondApprover = secondApprover; }
    public String getFolderPath() { return folderPath; }
    public void setFolderPath(String folderPath) { this.folderPath = folderPath; }
    public boolean isLocked() { return locked; }
    public void setLocked(boolean locked) { this.locked = locked; }
    public String getArchiveReference() { return archiveReference; }
    public void setArchiveReference(String archiveReference) { this.archiveReference = archiveReference; }
    public Instant getArchivedAt() { return archivedAt; }
    public void setArchivedAt(Instant archivedAt) { this.archivedAt = archivedAt; }
    public String getProcessInstanceId() { return processInstanceId; }
    public void setProcessInstanceId(String processInstanceId) { this.processInstanceId = processInstanceId; }
    public String getCurrentAssignee() { return currentAssignee; }
    public void setCurrentAssignee(String currentAssignee) { this.currentAssignee = currentAssignee; }
    public int getSubmissionRound() { return submissionRound; }
    public void setSubmissionRound(int submissionRound) { this.submissionRound = submissionRound; }
    public long getVersion() { return version; }
    public List<CaseDocument> getDocuments() { return documents; }
    public List<ApprovalRecord> getApprovals() { return approvals; }
}
