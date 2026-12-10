package com.example.caseapp.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/** Immutable version of a document. Prior versions are never overwritten (BR-03). */
@Entity
@Table(name = "document_versions",
       uniqueConstraints = @UniqueConstraint(columnNames = {"document_id", "versionNumber"}))
public class DocumentVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "document_id")
    private CaseDocument document;

    private int versionNumber;

    /** bytea on PostgreSQL, binary on H2 (no @Lob: avoids PostgreSQL large-object OIDs). */
    @JdbcTypeCode(SqlTypes.LONGVARBINARY)
    @Column(nullable = false, length = 50_000_000)
    private byte[] content;

    @Column(length = 120)
    private String contentType;

    @Column(length = 255)
    private String originalFilename;

    private long sizeBytes;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Column(length = 500)
    private String changeNote;

    @Column(nullable = false, length = 60)
    private String createdBy;

    @Column(nullable = false)
    private Instant createdAt;

    public boolean isText() {
        return contentType != null && (contentType.startsWith("text/") || contentType.contains("json")
                || contentType.contains("xml"));
    }

    public String getTextContent() {
        return content == null ? "" : new String(content, StandardCharsets.UTF_8);
    }

    public Long getId() { return id; }
    public CaseDocument getDocument() { return document; }
    public void setDocument(CaseDocument document) { this.document = document; }
    public int getVersionNumber() { return versionNumber; }
    public void setVersionNumber(int versionNumber) { this.versionNumber = versionNumber; }
    public byte[] getContent() { return content; }
    public void setContent(byte[] content) { this.content = content; }
    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }
    public String getOriginalFilename() { return originalFilename; }
    public void setOriginalFilename(String originalFilename) { this.originalFilename = originalFilename; }
    public long getSizeBytes() { return sizeBytes; }
    public void setSizeBytes(long sizeBytes) { this.sizeBytes = sizeBytes; }
    public String getSha256() { return sha256; }
    public void setSha256(String sha256) { this.sha256 = sha256; }
    public String getChangeNote() { return changeNote; }
    public void setChangeNote(String changeNote) { this.changeNote = changeNote; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
