package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * One record the sweep cannot handle must not stop it handling the others, and must be retried
 * by a later sweep. Failures are injected with spies around the real beans.
 */
@BlobStorageIntegrationTest
class ReconciliationIsolationTest {

    static final Duration STALE_AFTER = Duration.ofHours(1);

    @Autowired FileService fileService;
    @Autowired ReconciliationService reconciliation;
    @Autowired JdbcClient jdbc;
    @MockitoSpyBean StorageClient storage;
    @MockitoSpyBean FileRecordRepository files;

    @AfterEach
    void unstub() {
        reset(storage, files);
    }

    @Test
    void anObjectThatWillNotDelete_doesNotStopTheSweep_andIsRetriedNextTime() throws Exception {
        var stuck = upload("stuck.txt", 100, new byte[10_000]);
        var fine = upload("fine.txt", 100, new byte[100]);
        var stuckKey = files.findById(stuck).orElseThrow().getStorageKey();
        doThrow(SdkClientException.create("storage unavailable")).when(storage).delete(eq(stuckKey));

        var first = reconciliation.reconcile(STALE_AFTER);

        assertThat(status(fine)).as("the upload the sweep can settle").isEqualTo(FileStatus.COMPLETED);
        assertThat(first.retryLater()).as("records left for a later sweep").isGreaterThanOrEqualTo(1);
        assertThat(storage.exists(stuckKey)).as("the object that would not delete, for now").isTrue();

        reset(storage);
        reconciliation.reconcile(STALE_AFTER);

        assertThat(status(stuck)).isEqualTo(FileStatus.FAILED);
        assertThat(storage.exists(stuckKey)).as("the object, after the next sweep").isFalse();
    }

    @Test
    void aRecordThatCannotBeFailed_doesNotStopTheSweep() throws Exception {
        var neverSent = initiate("never-sent.txt");
        var fine = upload("fine-too.txt", 100, new byte[100]);
        doThrow(new DataAccessResourceFailureException("database hiccup")).when(files).markFailed(eq(neverSent));

        var result = reconciliation.reconcile(STALE_AFTER);

        assertThat(status(fine)).as("the upload the sweep can settle").isEqualTo(FileStatus.COMPLETED);
        assertThat(status(neverSent)).as("the record that could not be failed, left for later").isEqualTo(FileStatus.PENDING);
        assertThat(result.retryLater()).isGreaterThanOrEqualTo(1);
    }

    private UUID upload(String name, long declared, byte[] actual) throws Exception {
        var upload = (UploadInstruction.DirectUpload) fileService.initiateUpload(
                "direct-naive", "user1", name, "text/plain", declared);
        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), actual);
        BlobTestSupport.backdate(jdbc, upload.fileId(), STALE_AFTER.plusMinutes(1));
        return upload.fileId();
    }

    private UUID initiate(String name) {
        var instruction = fileService.initiateUpload("direct-naive", "user1", name, "text/plain", 100);
        BlobTestSupport.backdate(jdbc, instruction.fileId(), STALE_AFTER.plusMinutes(1));
        return instruction.fileId();
    }

    private FileStatus status(UUID fileId) {
        return files.findById(fileId).orElseThrow().getStatus();
    }
}
