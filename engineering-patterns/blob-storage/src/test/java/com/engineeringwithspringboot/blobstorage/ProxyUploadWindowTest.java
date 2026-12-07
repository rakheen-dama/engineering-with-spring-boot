package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * The sweep's cleanup assumes nothing writes a key once its upload window (the URL lifetime)
 * has passed. A presigned URL enforces that by expiring; a proxy upload goes through the
 * server, so the server must enforce the same window, including for an upload still in
 * flight while the sweep runs.
 */
@BlobStorageIntegrationTest
class ProxyUploadWindowTest {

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
    void aProxyUploadThatFinishesAfterTheSweepCleanedItsKey_leavesNoObject() {
        var upload = initiate("slow.bin");
        // The bytes are still on their way when the sweep fails the record and cleans its key.
        doAnswer(call -> {
            BlobTestSupport.backdate(jdbc, upload.fileId(), STALE_AFTER.plusMinutes(1));
            reconciliation.reconcile(STALE_AFTER);
            return call.callRealMethod();
        }).when(storage).upload(anyString(), any(), anyString(), anyLong());

        var thrown = catchThrowable(() -> fileService.uploadBytes(upload.fileId(), bytes(100), 100));

        assertThat(storage.exists(upload.storageKey())).as("object of an upload that finished after its key was cleaned").isFalse();
        assertThat(thrown).as("what the uploader is told").isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aProxyUploadToAFailedRecord_isRefused_andWritesNothing() {
        var upload = initiate("too-late.bin");
        files.markFailed(upload.fileId());

        var thrown = catchThrowable(() -> fileService.uploadBytes(upload.fileId(), bytes(100), 100));

        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(storage.exists(upload.storageKey())).as("object written for a FAILED record").isFalse();
    }

    @Test
    void aProxyUploadAfterItsWindowClosed_isRefused_andWritesNothing() {
        var upload = initiate("window-closed.bin");
        BlobTestSupport.backdate(jdbc, upload.fileId(), FileUploadStrategy.UPLOAD_URL_TTL.plusMinutes(1));

        var thrown = catchThrowable(() -> fileService.uploadBytes(upload.fileId(), bytes(100), 100));

        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(storage.exists(upload.storageKey())).as("object written after the upload window").isFalse();
    }

    private UploadInstruction.ProxyUpload initiate(String name) {
        return (UploadInstruction.ProxyUpload) fileService.initiateUpload(
                "proxy", "user1", name, "application/octet-stream", 100);
    }

    private static ByteArrayInputStream bytes(int n) {
        return new ByteArrayInputStream(new byte[n]);
    }
}
