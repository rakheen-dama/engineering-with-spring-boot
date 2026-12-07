package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The sweep decides what to delete from what storage holds, not from a flag in the database:
 * any object under an upload key whose record is FAILED (or missing) is deleted, on every sweep,
 * however and whenever it got there. Objects of PENDING and COMPLETED records are kept.
 */
@BlobStorageIntegrationTest
class OrphanScanTest {

    static final Duration STALE_AFTER = Duration.ofHours(1);

    @Autowired FileService fileService;
    @Autowired ReconciliationService reconciliation;
    @Autowired FileRecordRepository files;
    @Autowired StorageClient storage;
    @Autowired JdbcClient jdbc;

    // A late write lands after a sweep already cleaned the key, and its writer dies before it
    // can report it (or its own delete fails). Nothing in the database says to look again.
    @Test
    void anObjectThatAppearsAfterASweepCleanedTheKey_isDeletedByTheNextSweep() {
        var fileId = initiate("late.bin");
        var key = keyOf(fileId);
        BlobTestSupport.backdate(jdbc, fileId, STALE_AFTER.plusMinutes(1));
        reconciliation.reconcile(STALE_AFTER);
        assertThat(files.findById(fileId).orElseThrow().getStatus()).isEqualTo(FileStatus.FAILED);

        put(key, 10_000);
        reconciliation.reconcile(STALE_AFTER);

        assertThat(storage.exists(key)).as("object under a FAILED key, after the next sweep").isFalse();
    }

    @Test
    void anObjectWithNoRecord_isDeleted() {
        var key = FileRecord.DEFAULT_KEY_PREFIX + "orphan-scan-test/" + UUID.randomUUID() + "/stray.bin";
        put(key, 100);

        reconciliation.reconcile(STALE_AFTER);

        assertThat(storage.exists(key)).as("object no record points to").isFalse();
    }

    @Test
    void objectsOfPendingAndCompletedRecords_areKept() throws Exception {
        var pending = initiate("in-flight.bin");
        put(keyOf(pending), 100);
        var completed = (UploadInstruction.DirectUpload) fileService.initiateUpload(
                "direct-naive", "user1", "done.bin", "text/plain", 100);
        BlobTestSupport.put(completed.presignedUrl(), completed.contentType(), new byte[100]);
        fileService.completeUpload(completed.fileId());

        reconciliation.reconcile(STALE_AFTER);

        assertThat(storage.exists(keyOf(pending))).as("object of a PENDING record").isTrue();
        assertThat(storage.exists(keyOf(completed.fileId()))).as("object of a COMPLETED record").isTrue();
    }

    @Test
    void objectsYoungerThanTheMinimumAge_areKept() {
        var key = FileRecord.DEFAULT_KEY_PREFIX + "orphan-scan-test/" + UUID.randomUUID() + "/fresh.bin";
        put(key, 100);

        reconciliation.reconcile(STALE_AFTER, STALE_AFTER);

        assertThat(storage.exists(key)).as("an orphan younger than the minimum age").isTrue();
    }

    private UUID initiate(String name) {
        return fileService.initiateUpload("direct-naive", "user1", name, "text/plain", 100).fileId();
    }

    private String keyOf(UUID fileId) {
        return files.findById(fileId).orElseThrow().getStorageKey();
    }

    private void put(String key, int size) {
        storage.upload(key, new ByteArrayInputStream(new byte[size]), "text/plain", size);
    }
}
