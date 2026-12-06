package com.engineeringwithspringboot.blobstorage;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Service;

// Settles uploads whose client never called back. No transaction spans the loop:
// each record is checked against storage, then moved out of PENDING by its own
// conditional UPDATE, so a client finishing mid-sweep wins cleanly.
@Service
public class ReconciliationService {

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

        int completed = 0, failed = 0, skipped = 0;
        for (var record : stale) {
            switch (fileService.completeUpload(record.getId())) {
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
        return new ReconciliationResult(stale.size(), completed, failed, skipped);
    }

    /** {@code skipped}: the client settled the record while the sweep was looking at it. */
    public record ReconciliationResult(int inspected, int completed, int failed, int skipped) {}
}
