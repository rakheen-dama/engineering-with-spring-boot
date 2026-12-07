package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A presigned PUT admitted just before its URL expires can keep streaming, and its object only
 * appears when the upload commits. The sweep's cleanup of a FAILED key runs once, so it must
 * wait until any admitted upload has had time to finish (cleanup-after), not just until the
 * record is stale.
 */
@BlobStorageIntegrationTest
class SlowUploadCleanupTest {

    static final Duration STALE_AFTER = Duration.ofHours(1);
    static final Duration CLEANUP_AFTER = Duration.ofHours(2);

    @Autowired FileService fileService;
    @Autowired ReconciliationService reconciliation;
    @Autowired FileRecordRepository files;
    @Autowired StorageClient storage;
    @Autowired JdbcClient jdbc;

    @Test
    void anUploadThatCommitsAfterTheRecordIsStale_isStillCleanedUp() {
        var instruction = fileService.initiateUpload("direct-naive", "user1", "slow.bin", "text/plain", 100);
        var key = files.findById(instruction.fileId()).orElseThrow().getStorageKey();

        // Stale but not yet past cleanup-after: the sweep fails the record (no object yet).
        BlobTestSupport.backdate(jdbc, instruction.fileId(), STALE_AFTER.plusMinutes(1));
        reconciliation.reconcile(STALE_AFTER, CLEANUP_AFTER);
        assertThat(files.findById(instruction.fileId()).orElseThrow().getStatus()).isEqualTo(FileStatus.FAILED);

        // The slow upload, admitted before its URL expired, commits now.
        storage.upload(key, new ByteArrayInputStream(new byte[10_000]), "text/plain", 10_000);

        BlobTestSupport.backdate(jdbc, instruction.fileId(), CLEANUP_AFTER.plusMinutes(1));
        reconciliation.reconcile(STALE_AFTER, CLEANUP_AFTER);

        assertThat(storage.exists(key)).as("object of the slow upload, after cleanup-after").isFalse();
    }
}
