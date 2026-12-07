package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * An oversized upload is rejected by deleting its object and failing its record. If the app
 * dies (or the delete fails) between those two steps, the next reconciliation sweep must
 * still leave no object behind for a failed record.
 *
 * <p>The failure is injected with a spy around the real {@link StorageClient}: the first
 * delete throws, as a crash or a storage outage would, and every later call is real.
 */
@BlobStorageIntegrationTest
class OversizedDeleteFailureTest {

    static final Duration STALE_AFTER = Duration.ofHours(1);

    @Autowired FileService fileService;
    @Autowired ReconciliationService reconciliation;
    @Autowired FileRecordRepository files;
    @Autowired JdbcClient jdbc;
    @MockitoSpyBean StorageClient storage;

    @Test
    void aDeleteThatFails_isRetriedBySweep_andNoOversizedObjectIsLeftBehind() throws Exception {
        var upload = (UploadInstruction.DirectUpload) fileService.initiateUpload(
                "direct-naive", "user1", "small.txt", "text/plain", 100);
        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), new byte[10_000]);
        var key = files.findById(upload.fileId()).orElseThrow().getStorageKey();

        doThrow(SdkClientException.create("storage unavailable"))
                .doCallRealMethod()
                .when(storage).delete(anyString());
        assertThatThrownBy(() -> fileService.completeUpload(upload.fileId()))
                .isInstanceOf(SdkClientException.class);

        BlobTestSupport.backdate(jdbc, upload.fileId(), STALE_AFTER.plusMinutes(1));
        reconciliation.reconcile(STALE_AFTER);

        assertThat(files.findById(upload.fileId()).orElseThrow().getStatus())
                .as("record of the oversized upload").isEqualTo(FileStatus.FAILED);
        assertThat(storage.exists(key)).as("oversized object deleted after the sweep").isFalse();
    }
}
