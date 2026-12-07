package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.reset;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * Writes that go through the server (a proxy upload, a multipart completion) are checked before
 * they start, but can land after the sweep has failed the record and cleaned its key. Whatever
 * they leave must still be reclaimed, even if the first attempt to delete it fails.
 */
@BlobStorageIntegrationTest
class LateServerWriteTest {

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
    void aMultipartCompletionThatCommitsAfterCleanup_leavesNoObject() throws Exception {
        var multipart = (UploadInstruction.MultipartUpload) fileService.initiateUpload(
                "multipart", "user1", "late-multipart.bin", "application/octet-stream", 100);
        var key = files.findById(multipart.fileId()).orElseThrow().getStorageKey();
        var part = multipart.partUrls().getFirst();
        var etag = BlobTestSupport.put(part.presignedUrl(), "application/octet-stream", new byte[100])
                .headers().firstValue("ETag").orElseThrow();

        // The completion is already committing in storage, so the sweep's abort finds nothing to abort.
        doNothing().when(storage).abortMultipartUploads(eq(key));
        doAnswer(call -> {
            BlobTestSupport.backdate(jdbc, multipart.fileId(), STALE_AFTER.plusMinutes(1));
            reconciliation.reconcile(STALE_AFTER);        // fails the record and cleans its key
            return call.callRealMethod();                 // then the completion lands
        }).when(storage).completeMultipartUpload(eq(key), anyString(), any());

        var thrown = catchThrowable(() -> fileService.completeMultipartUpload(
                multipart.fileId(), multipart.uploadId(), List.of(new CompletedPart(part.partNumber(), etag))));

        assertThat(storage.exists(key)).as("object of a completion that landed after cleanup").isFalse();
        assertThat(thrown).as("what the client is told").isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aLateProxyUploadWhoseDeleteFails_isReclaimedByTheNextSweep() {
        var upload = (UploadInstruction.ProxyUpload) fileService.initiateUpload(
                "proxy", "user1", "late-proxy.bin", "application/octet-stream", 100);
        doAnswer(call -> {
            BlobTestSupport.backdate(jdbc, upload.fileId(), STALE_AFTER.plusMinutes(1));
            reconciliation.reconcile(STALE_AFTER);        // fails the record and cleans its key
            return call.callRealMethod();                 // then the upload lands
        }).when(storage).upload(eq(upload.storageKey()), any(), anyString(), anyLong());
        var deletes = new AtomicInteger();
        doAnswer(call -> {
            if (deletes.incrementAndGet() == 2) throw SdkClientException.create("storage unavailable");
            return call.callRealMethod();                 // 1st: the sweep's; 2nd: the late writer's
        }).when(storage).delete(eq(upload.storageKey()));

        catchThrowable(() -> fileService.uploadBytes(upload.fileId(), new ByteArrayInputStream(new byte[100]), 100));
        assertThat(storage.exists(upload.storageKey())).as("the late object, before the next sweep").isTrue();

        reconciliation.reconcile(STALE_AFTER);

        assertThat(storage.exists(upload.storageKey())).as("the late object, after the next sweep").isFalse();
    }
}
