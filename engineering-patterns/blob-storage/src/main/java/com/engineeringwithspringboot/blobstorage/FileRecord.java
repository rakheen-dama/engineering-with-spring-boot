package com.engineeringwithspringboot.blobstorage;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "files")
public class FileRecord {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String userId;

    @Column(nullable = false)
    private String fileName;

    @Column(nullable = false)
    private String contentType;

    @Column(nullable = false)
    private long sizeBytes;

    @Column(nullable = false, unique = true)
    private String storageKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private FileStatus status;

    private String checksum;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    protected FileRecord() {}

    public static final String DEFAULT_KEY_PREFIX = "uploads/";

    public static FileRecord createPending(String userId, String fileName,
                                           String contentType, long sizeBytes) {
        return createPending(DEFAULT_KEY_PREFIX, userId, fileName, contentType, sizeBytes);
    }

    /** {@code keyPrefix} lets a strategy put its objects where storage can watch them. */
    public static FileRecord createPending(String keyPrefix, String userId, String fileName,
                                           String contentType, long sizeBytes) {
        var record = new FileRecord();
        record.id = UUID.randomUUID();
        record.userId = userId;
        record.fileName = fileName;
        record.contentType = contentType;
        record.sizeBytes = sizeBytes;
        record.storageKey = keyPrefix + storageKeyFor(record.id, fileName);
        record.status = FileStatus.PENDING;
        record.createdAt = Instant.now();
        record.updatedAt = Instant.now();
        return record;
    }

    // The key is built from the server-generated id; the client's filename is
    // reduced to a safe last segment so it can never escape the id's prefix.
    static String storageKeyFor(UUID id, String fileName) {
        var lastSegment = fileName.substring(
                Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\')) + 1);
        var safeName = lastSegment.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safeName.isEmpty() || safeName.equals(".") || safeName.equals("..")) {
            safeName = "file";
        }
        return id + "/" + safeName;
    }

    public UUID getId() { return id; }
    public String getUserId() { return userId; }
    public String getFileName() { return fileName; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public void setSizeBytes(long sizeBytes) { this.sizeBytes = sizeBytes; }
    public String getStorageKey() { return storageKey; }
    public FileStatus getStatus() { return status; }
    public void setStatus(FileStatus status) { this.status = status; }
    public String getChecksum() { return checksum; }
    public void setChecksum(String checksum) { this.checksum = checksum; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
