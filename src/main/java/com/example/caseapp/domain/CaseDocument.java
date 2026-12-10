package com.example.caseapp.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** A document inside a case folder; content lives in its {@link DocumentVersion}s (FR-05). */
@Entity
@Table(name = "case_documents")
public class CaseDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "case_id")
    private CaseFile caseFile;

    @Column(nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DocumentType docType;

    private int currentVersion;

    @Column(nullable = false, length = 60)
    private String createdBy;

    @Column(nullable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "document", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("versionNumber DESC")
    private List<DocumentVersion> versions = new ArrayList<>();

    public Optional<DocumentVersion> current() {
        return versions.stream().filter(v -> v.getVersionNumber() == currentVersion).findFirst();
    }

    public Optional<DocumentVersion> version(int number) {
        return versions.stream().filter(v -> v.getVersionNumber() == number).findFirst();
    }

    /** "docId:vN" - used to bind approvals to exact versions (FR-11). */
    public String versionKey() {
        return id + ":v" + currentVersion;
    }

    public Long getId() { return id; }
    public CaseFile getCaseFile() { return caseFile; }
    public void setCaseFile(CaseFile caseFile) { this.caseFile = caseFile; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public DocumentType getDocType() { return docType; }
    public void setDocType(DocumentType docType) { this.docType = docType; }
    public int getCurrentVersion() { return currentVersion; }
    public void setCurrentVersion(int currentVersion) { this.currentVersion = currentVersion; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public List<DocumentVersion> getVersions() { return versions; }
}
