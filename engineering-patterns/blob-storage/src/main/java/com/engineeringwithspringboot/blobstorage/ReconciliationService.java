package com.engineeringwithspringboot.blobstorage;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import com.engineeringwithspringboot.blobstorage.strategy.DirectEventedUploadStrategy;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

// Two passes.
// 1. Settle uploads whose client never called back. No transaction spans the loop: each
//    record is checked against storage, then moved out of PENDING by its own conditional
//    UPDATE, so a client finishing mid-sweep wins cleanly.
// 2. Orphan scan: list what storage holds under the upload prefixes and delete every object
//    (and abort every open multipart upload) whose record is FAILED or missing. Storage, not a
//    flag in the database, says what is left, so an object that appears at any time (a late
//    upload, a delete that failed, a crash between failing a record and deleting its object)
//    is found by the next sweep.
// Each record and each object is handled on its own: one that throws is left for the next
// sweep and does not stop the others.
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    /** Where upload objects live. Anything else in the bucket is not the scan's business. */
    static final List<String> UPLOAD_PREFIXES =
            List.of(FileRecord.DEFAULT_KEY_PREFIX, DirectEventedUploadStrategy.KEY_PREFIX);

    private final FileRecordRepository repository;
    private final StorageClient storage;
    private final FileService fileService;

    public ReconciliationService(FileRecordRepository repository, StorageClient storage,
                                 FileService fileService) {
        this.repository = repository;
        this.storage = storage;
        this.fileService = fileService;
    }

    /** For tests: the orphan scan deletes orphans of any age. */
    public ReconciliationResult reconcile(Duration staleAfter) {
        return reconcile(staleAfter, Duration.ZERO);
    }

    public ReconciliationResult reconcile(Duration staleAfter, Duration orphanMinAge) {
        var stale = repository.findByStatusAndCreatedAtBefore(
                FileStatus.PENDING, Instant.now().minus(staleAfter));

        int completed = 0, failed = 0, skipped = 0, retryLater = 0, orphans = 0;
        for (var record : stale) {
            try {
                switch (fileService.completeUpload(record.getId())) {
                    case UploadResult.Completed c -> completed++;
                    case UploadResult.Failed f -> failed++;
                    case UploadResult.AlreadyCompleted a -> skipped++;
                    case UploadResult.NotYetUploaded n -> {
                        if (repository.markFailed(record.getId()) == 1) failed++;
                        else skipped++;
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Could not settle {} ({}); leaving it for the next sweep", record.getId(), e.toString());
                retryLater++;
            }
        }

        var oldEnough = Instant.now().minus(orphanMinAge);
        for (var prefix : UPLOAD_PREFIXES) {
            for (var object : storage.listObjects(prefix)) {
                if (object.lastModified().isAfter(oldEnough)) continue;
                try {
                    if (isOrphan(object.key())) {
                        storage.delete(object.key());
                        orphans++;
                    }
                } catch (RuntimeException e) {
                    log.warn("Could not delete orphan {} ({}); leaving it for the next sweep", object.key(), e.toString());
                    retryLater++;
                }
            }
            for (var upload : storage.listMultipartUploads(prefix)) {
                if (upload.initiated().isAfter(oldEnough)) continue;
                try {
                    if (isOrphan(upload.key())) {
                        storage.abortMultipartUpload(upload.key(), upload.uploadId());
                        orphans++;
                    }
                } catch (RuntimeException e) {
                    log.warn("Could not abort orphan upload {} ({}); leaving it for the next sweep", upload.key(), e.toString());
                    retryLater++;
                }
            }
        }
        return new ReconciliationResult(stale.size(), completed, failed, skipped, retryLater, orphans);
    }

    // FAILED is final and keys are unique per record, so neither answer can change later.
    // PENDING (still being settled) and COMPLETED keep their objects.
    private boolean isOrphan(String key) {
        return repository.findByStorageKey(key)
                .map(record -> record.getStatus() == FileStatus.FAILED)
                .orElse(true);
    }

    /**
     * {@code skipped}: the client settled the record while the sweep was looking at it.
     * {@code retryLater}: a record or object threw; it is left as it was for the next sweep.
     * {@code orphans}: objects deleted and multipart uploads aborted because their record is
     * FAILED or missing.
     */
    public record ReconciliationResult(int inspected, int completed, int failed, int skipped,
                                       int retryLater, int orphans) {}
}
