package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * One record the sweep cannot settle (its oversized object keeps refusing to be deleted) must
 * not stop the sweep from settling the others. It stays PENDING for a later sweep to retry.
 */
@BlobStorageIntegrationTest
class ReconciliationIsolationTest {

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

    @Test
    void aRecordThatKeepsFailing_doesNotStopTheSweepSettlingTheOthers() throws Exception {
        var stuck = upload("stuck.txt", 100, new byte[10_000]);
        var fine = upload("fine.txt", 100, new byte[100]);
        var stuckKey = files.findById(stuck.fileId()).orElseThrow().getStorageKey();
        doThrow(SdkClientException.create("storage unavailable"))
                .when(storage).deleteIfUnchanged(eq(stuckKey), anyString());
        doThrow(SdkClientException.create("storage unavailable"))
                .when(storage).delete(eq(stuckKey));

        var result = reconciliation.reconcile(STALE_AFTER);

        assertThat(files.findById(fine.fileId()).orElseThrow().getStatus())
                .as("the upload the sweep can settle").isEqualTo(FileStatus.COMPLETED);
        assertThat(files.findById(stuck.fileId()).orElseThrow().getStatus())
                .as("the upload whose delete keeps failing, left for the next sweep").isEqualTo(FileStatus.PENDING);
        assertThat(result.retryLater()).as("records left for a later sweep").isGreaterThanOrEqualTo(1);
    }

    private UploadInstruction.DirectUpload upload(String name, long declared, byte[] actual) throws Exception {
        var upload = (UploadInstruction.DirectUpload) fileService.initiateUpload(
                "direct-naive", "user1", name, "text/plain", declared);
        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), actual);
        BlobTestSupport.backdate(jdbc, upload.fileId(), STALE_AFTER.plusMinutes(1));
        return upload;
    }
}
