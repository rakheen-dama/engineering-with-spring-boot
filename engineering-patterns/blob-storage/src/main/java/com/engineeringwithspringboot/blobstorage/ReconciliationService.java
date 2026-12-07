package com.engineeringwithspringboot.blobstorage;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

// Settles uploads whose client never called back, then cleans up after failed ones.
// No transaction spans the loops: each record is checked against storage, then moved out
// of PENDING by its own conditional UPDATE, so a client finishing mid-sweep wins cleanly.
// Each record is handled on its own: one that throws is left for the next sweep and does
// not stop the others.
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final FileRecordRepository repository;
    private final StorageClient storage;
    private final FileService fileService;

    public ReconciliationService(FileRecordRepository repository, StorageClient storage,
                                 FileService fileService) {
        this.repository = repository;
        this.storage = storage;
        this.fileService = fileService;
    }

    /** For tests that don't exercise the cleanup timing: cleans up as soon as records are stale. */
    public ReconciliationResult reconcile(Duration staleAfter) {
        return reconcile(staleAfter, staleAfter);
    }

    public ReconciliationResult reconcile(Duration staleAfter, Duration cleanupAfter) {
        // staleAfter exceeds the upload URL lifetime (ReconciliationScheduler checks), so no
        // new upload can start for a record older than this.
        var cutoff = Instant.now().minus(staleAfter);
        var stale = repository.findByStatusAndCreatedAtBefore(FileStatus.PENDING, cutoff);

        int completed = 0, failed = 0, skipped = 0, retryLater = 0, cleaned = 0;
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

        // A FAILED record can still have something under its key: the app died (or the delete
        // failed) right after failing it, an upload arrived after it failed, or a multipart
        // upload left parts behind. This cleanup runs once, so it waits for cleanupAfter
        // (> URL lifetime + MAX_UPLOAD_DURATION): by then any upload admitted before the
        // URL expired has committed or given up.
        for (var record : repository.findFailedNotCleanedBefore(Instant.now().minus(cleanupAfter))) {
            try {
                storage.delete(record.getStorageKey());
                storage.abortMultipartUploads(record.getStorageKey());
                repository.markCleaned(record.getId());
                cleaned++;
            } catch (RuntimeException e) {
                log.warn("Could not clean up {} ({}); leaving it for the next sweep", record.getId(), e.toString());
                retryLater++;
            }
        }
        return new ReconciliationResult(stale.size(), completed, failed, skipped, retryLater, cleaned);
    }

    /**
     * {@code skipped}: the client settled the record while the sweep was looking at it.
     * {@code retryLater}: a record threw; it is left as it was for the next sweep.
     * {@code cleaned}: FAILED records whose storage key was emptied.
     */
    public record ReconciliationResult(int inspected, int completed, int failed, int skipped,
                                       int retryLater, int cleaned) {}
}
