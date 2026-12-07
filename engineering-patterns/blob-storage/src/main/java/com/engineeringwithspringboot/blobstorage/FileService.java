package com.engineeringwithspringboot.blobstorage;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class FileService {

    private static final Logger log = LoggerFactory.getLogger(FileService.class);

    private final Map<String, FileUploadStrategy> strategies;
    private final FileRecordRepository repository;
    private final StorageClient storage;

    public FileService(Map<String, FileUploadStrategy> strategies,
                       FileRecordRepository repository,
                       StorageClient storage) {
        this.strategies = Map.copyOf(strategies);
        this.repository = repository;
        this.storage = storage;
    }

    public UploadInstruction initiateUpload(String strategy, String userId,
                                            String fileName, String contentType,
                                            long sizeBytes) {
        return resolve(strategy).initiateUpload(userId, fileName, contentType, sizeBytes);
    }

    // A proxy upload gets the same write window as a presigned URL: the record must be
    // PENDING and younger than the URL lifetime. The sweep's cleanup of FAILED records
    // relies on nothing writing a key after that window.
    public void uploadBytes(UUID fileId, InputStream content, long size) {
        var record = getFile(fileId);
        if (record.getStatus() != FileStatus.PENDING) {
            throw new IllegalStateException("File " + fileId + " is " + record.getStatus());
        }
        if (Instant.now().isAfter(record.getCreatedAt().plus(FileUploadStrategy.UPLOAD_URL_TTL))) {
            throw new IllegalStateException("The upload window for file " + fileId + " has closed");
        }
        storage.upload(record.getStorageKey(), content, record.getContentType(), size);
        reclaimIfFailedMeanwhile(fileId, record.getStorageKey());
    }

    public void completeMultipartUpload(UUID fileId, String uploadId, List<CompletedPart> parts) {
        var record = getFile(fileId);
        if (record.getStatus() != FileStatus.PENDING) {
            throw new IllegalStateException("File " + fileId + " is " + record.getStatus());
        }
        var awsParts = parts.stream()
                .map(p -> software.amazon.awssdk.services.s3.model.CompletedPart.builder()
                        .partNumber(p.partNumber())
                        .eTag(p.etag())
                        .build())
                .toList();
        storage.completeMultipartUpload(record.getStorageKey(), uploadId, awsParts);
        reclaimIfFailedMeanwhile(fileId, record.getStorageKey());
    }

    // A write through the server (proxy upload, multipart completion) was checked before it
    // started, but can land after the sweep failed the record and cleaned its key. Either the
    // sweep's delete ran after our write, or this check sees FAILED. Then put the key back on
    // the sweep's list first, and only then delete: if the delete fails, or we die, the next
    // sweep reclaims the object.
    private void reclaimIfFailedMeanwhile(UUID fileId, String key) {
        if (getFile(fileId).getStatus() != FileStatus.FAILED) {
            return;
        }
        repository.markNotCleaned(fileId);
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.warn("Could not delete the late object of {} ({}); the sweep will", fileId, e.toString());
        }
        throw new IllegalStateException("File " + fileId + " failed while its bytes were being written");
    }

    // Called by the client after it uploads, by storage events (completeUploadForKey),
    // and by the reconciliation sweep for clients that never call back.
    // Storage is the source of truth; the database
    // only moves out of PENDING through a conditional UPDATE, so concurrent callers
    // cannot overwrite each other's result.
    public UploadResult completeUpload(UUID fileId) {
        var record = getFile(fileId);
        return switch (record.getStatus()) {
            case COMPLETED -> new UploadResult.AlreadyCompleted(record);
            case FAILED -> new UploadResult.Failed(fileId, "upload was abandoned or rejected");
            case PENDING -> settle(record);
        };
    }

    // Storage reported that an object was created. Settle the record that owns the key
    // through completeUpload, like every other caller. A key with no record is ignored.
    public Optional<UploadResult> completeUploadForKey(String storageKey) {
        return repository.findByStorageKey(storageKey)
                .map(record -> completeUpload(record.getId()));
    }

    private UploadResult settle(FileRecord record) {
        var fileId = record.getId();
        var key = record.getStorageKey();
        if (!storage.exists(key)) {
            return new UploadResult.NotYetUploaded(fileId);
        }
        long actualSize = storage.objectSize(key);
        if (actualSize != record.getSizeBytes()) {
            // Fail the record first: the conditional PENDING -> FAILED update makes this caller
            // the only one who decides, so no other caller can complete it afterwards. Then
            // delete the object. If that delete fails (or we die before it), the record is
            // FAILED with an object still under its key; the reconciliation sweep deletes it
            // once the upload URL has expired.
            if (repository.markFailed(fileId) == 0) {
                return completeUpload(fileId); // someone else settled it first
            }
            try {
                storage.delete(key);
            } catch (RuntimeException e) {
                log.warn("Could not delete the oversized object of {} ({}); the sweep will", fileId, e.toString());
            }
            return new UploadResult.Failed(fileId,
                    "declared " + record.getSizeBytes() + " bytes, received " + actualSize);
        }
        if (repository.markCompleted(fileId, actualSize) == 0) {
            return completeUpload(fileId);
        }
        return new UploadResult.Completed(getFile(fileId));
    }

    public FileRecord getFile(UUID fileId) {
        return repository.findById(fileId)
                .orElseThrow(() -> new FileNotFoundException(fileId));
    }

    public String downloadUrl(UUID fileId, Duration ttl) {
        var record = getFile(fileId);
        if (record.getStatus() != FileStatus.COMPLETED) {
            throw new IllegalStateException("File " + fileId + " is " + record.getStatus());
        }
        return storage.presignedDownloadUrl(record.getStorageKey(), ttl);
    }

    public Set<String> availableStrategies() {
        return strategies.keySet();
    }

    private FileUploadStrategy resolve(String name) {
        var strategy = strategies.get(name);
        if (strategy == null) {
            throw new UnknownStrategyException(name, strategies.keySet());
        }
        return strategy;
    }
}
