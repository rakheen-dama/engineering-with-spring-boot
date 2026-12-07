package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * Rejecting an oversized upload: fail the record, delete the object. These tests break that in
 * the places it can break, using a spy around the real {@link StorageClient} (calls that are not
 * stubbed go to RustFS). The rules:
 * <ul>
 *   <li>a COMPLETED record always has its object;</li>
 *   <li>once its upload URL has expired, a FAILED record has no object left behind.</li>
 * </ul>
 */
@BlobStorageIntegrationTest
class OversizedRejectionTest {

    static final Duration STALE_AFTER = Duration.ofHours(1);

    @Autowired FileService fileService;
    @Autowired ReconciliationService reconciliation;
    @Autowired FileRecordRepository files;
    @Autowired JdbcClient jdbc;
    @MockitoSpyBean StorageClient storage;

    @AfterEach
    void unstub() {
        reset(storage);
    }

    // A crash or a storage outage between failing the record and deleting the object.
    @Test
    void aDeleteThatFails_stillFailsTheRecord_andTheSweepDeletesTheObjectLater() throws Exception {
        var upload = upload("small.txt", 100, new byte[10_000]);
        var key = keyOf(upload.fileId());
        doThrow(SdkClientException.create("storage unavailable")).doCallRealMethod()
                .when(storage).delete(anyString());

        var result = fileService.completeUpload(upload.fileId());

        assertThat(result).as("what the caller is told").isInstanceOf(UploadResult.Failed.class);
        assertThat(status(upload.fileId())).isEqualTo(FileStatus.FAILED);

        BlobTestSupport.backdate(jdbc, upload.fileId(), STALE_AFTER.plusMinutes(1));
        reconciliation.reconcile(STALE_AFTER);

        assertThat(storage.exists(key)).as("oversized object, after the sweep").isFalse();
    }

    // Another settler completes the record from an earlier measurement (the client had uploaded
    // the right size, then replaced it with the oversized object this settler measured). It lands
    // right after this settler's delete.
    @Test
    void aCompletedRecordAlwaysHasItsObject() throws Exception {
        var upload = upload("raced.txt", 100, new byte[10_000]);
        var key = keyOf(upload.fileId());
        doAnswer(call -> {
            var deleted = call.callRealMethod();
            files.markCompleted(upload.fileId(), 100);          // the other settler's last step
            return deleted;
        }).when(storage).delete(eq(key));

        fileService.completeUpload(upload.fileId());

        if (status(upload.fileId()) == FileStatus.COMPLETED) {
            assertThat(storage.exists(key)).as("object of a COMPLETED record").isTrue();
        } else {
            assertThat(storage.exists(key)).as("object of a FAILED record").isFalse();
        }
    }

    // The client uploads again with its still-valid URL after the record was failed.
    @Test
    void anUploadAfterTheRecordFailed_isDeletedOnceItsUrlHasExpired() throws Exception {
        var upload = upload("again.txt", 100, new byte[10_000]);
        var key = keyOf(upload.fileId());
        fileService.completeUpload(upload.fileId());
        assertThat(status(upload.fileId())).isEqualTo(FileStatus.FAILED);

        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), new byte[10_000]);
        assertThat(storage.exists(key)).as("the late upload landed").isTrue();

        BlobTestSupport.backdate(jdbc, upload.fileId(), STALE_AFTER.plusMinutes(1));
        reconciliation.reconcile(STALE_AFTER);

        assertThat(storage.exists(key)).as("late upload, after the sweep").isFalse();
    }

    private UploadInstruction.DirectUpload upload(String name, long declared, byte[] actual) throws Exception {
        var upload = (UploadInstruction.DirectUpload) fileService.initiateUpload(
                "direct-naive", "user1", name, "text/plain", declared);
        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), actual);
        return upload;
    }

    private String keyOf(UUID fileId) {
        return files.findById(fileId).orElseThrow().getStorageKey();
    }

    private FileStatus status(UUID fileId) {
        return files.findById(fileId).orElseThrow().getStatus();
    }
}
