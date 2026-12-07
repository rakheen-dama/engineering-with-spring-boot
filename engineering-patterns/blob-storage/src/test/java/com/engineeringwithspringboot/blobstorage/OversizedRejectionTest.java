package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * Rejecting an oversized upload means deleting its object and failing its record. These tests
 * break that in the two places it can break, using a spy around the real {@link StorageClient}
 * (every call not stubbed goes to RustFS):
 * <ul>
 *   <li>the delete fails (a crash or a storage outage) before the record is failed;</li>
 *   <li>a correct-size object replaces the oversized one between the size check and the delete.</li>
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

    @Test
    void aDeleteThatFails_isRetriedBySweep_andNoOversizedObjectIsLeftBehind() throws Exception {
        var upload = upload("small.txt", 100, new byte[10_000]);
        var key = keyOf(upload);

        doThrow(SdkClientException.create("storage unavailable")).doCallRealMethod()
                .when(storage).deleteIfUnchanged(anyString(), anyString());
        doThrow(SdkClientException.create("storage unavailable")).doCallRealMethod()
                .when(storage).delete(anyString());
        assertThatThrownBy(() -> fileService.completeUpload(upload.fileId()))
                .isInstanceOf(SdkClientException.class);

        BlobTestSupport.backdate(jdbc, upload.fileId(), STALE_AFTER.plusMinutes(1));
        reconciliation.reconcile(STALE_AFTER);

        assertThat(files.findById(upload.fileId()).orElseThrow().getStatus())
                .as("record of the oversized upload").isEqualTo(FileStatus.FAILED);
        assertThat(storage.exists(key)).as("oversized object deleted after the sweep").isFalse();
    }

    @Test
    void aCorrectSizeObjectThatReplacesTheOversizedOne_isKeptAndCompleted() throws Exception {
        var upload = upload("replaced.txt", 100, new byte[10_000]);
        var key = keyOf(upload);

        // The client re-uploads the right bytes just after the server measured the wrong ones,
        // i.e. just before whichever delete the server issues.
        doAnswer(call -> {
            put(key, new byte[100]);
            return call.callRealMethod();
        }).when(storage).deleteIfUnchanged(eq(key), anyString());
        doAnswer(call -> {
            put(key, new byte[100]);
            return call.callRealMethod();
        }).when(storage).delete(eq(key));

        fileService.completeUpload(upload.fileId());

        assertThat(storage.exists(key)).as("the correct-size replacement is still stored").isTrue();
        assertThat(files.findById(upload.fileId()).orElseThrow().getStatus())
                .as("record after the replacement").isEqualTo(FileStatus.COMPLETED);
    }

    private UploadInstruction.DirectUpload upload(String name, long declared, byte[] actual) throws Exception {
        var upload = (UploadInstruction.DirectUpload) fileService.initiateUpload(
                "direct-naive", "user1", name, "text/plain", declared);
        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), actual);
        return upload;
    }

    private String keyOf(UploadInstruction.DirectUpload upload) {
        return files.findById(upload.fileId()).orElseThrow().getStorageKey();
    }

    private void put(String key, byte[] bytes) {
        storage.upload(key, new ByteArrayInputStream(bytes), "text/plain", bytes.length);
    }
}
