package com.engineeringwithspringboot.blobstorage;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

// Settles uploads whose client never called back. No transaction spans the loop:
// each record is checked against storage, then moved out of PENDING by its own
// conditional UPDATE, so a client finishing mid-sweep wins cleanly.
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

    public ReconciliationResult reconcile(Duration staleAfter) {
        var stale = repository.findByStatusAndCreatedAtBefore(
                FileStatus.PENDING, Instant.now().minus(staleAfter));

        int completed = 0, failed = 0, skipped = 0, retryLater = 0;
        for (var record : stale) {
            UploadResult result;
            try {
                result = fileService.completeUpload(record.getId());
            } catch (RuntimeException e) {
                // One record storage won't settle (say, a delete that keeps failing) must not
                // stop the sweep for the others. It stays PENDING; the next sweep tries again.
                log.warn("Could not settle {} ({}); leaving it for the next sweep", record.getId(), e.toString());
                retryLater++;
                continue;
            }
            switch (result) {
                case UploadResult.Completed c -> completed++;
                case UploadResult.Failed f -> failed++;
                case UploadResult.AlreadyCompleted a -> skipped++;
                case UploadResult.NotYetUploaded n -> {
                    if (repository.markFailed(record.getId()) == 1) {
                        storage.abortMultipartUploads(record.getStorageKey());
                        failed++;
                    } else {
                        skipped++;
                    }
                }
            }
        }
        return new ReconciliationResult(stale.size(), completed, failed, skipped, retryLater);
    }

    /**
     * {@code skipped}: the client settled the record while the sweep was looking at it.
     * {@code retryLater}: settling the record threw; it stays PENDING for the next sweep.
     */
    public record ReconciliationResult(int inspected, int completed, int failed, int skipped, int retryLater) {}
}
