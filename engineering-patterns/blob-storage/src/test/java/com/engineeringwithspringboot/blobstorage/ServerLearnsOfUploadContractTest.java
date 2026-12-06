package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.blobstorage.storage.StorageProperties;
import java.time.Duration;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;

// The rule UploadContractTest cannot check: a client uploads its bytes straight to
// storage and then disappears without calling PUT /files/{id}/complete. The server
// must still find out, on its own, within seconds (not at the next hourly sweep).
@StorageEventsIntegrationTest
public abstract class ServerLearnsOfUploadContractTest {

    /** Generous for one HTTP hop from storage to the app; far below the sweep's hour. */
    protected static final Duration SERVER_FINDS_OUT_WITHIN = Duration.ofSeconds(15);

    @Autowired protected FileService fileService;
    @Autowired protected FileRecordRepository files;
    @Autowired protected StorageProperties storageProperties;
    @LocalServerPort protected int appPort;
    @Value("${storage.events.token}") protected String webhookToken;

    protected abstract String strategy();

    @Test
    void anUploadWhoseClientNeverCallsBackIsCompletedByTheServer() throws Exception {
        byte[] content = randomBytes(1500);
        var upload = initiate("walked-away.bin", content.length);

        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), content);
        // ...and the client is gone: no call to completeUpload.

        awaitCompleted(upload.fileId());
        assertThat(files.findById(upload.fileId()).orElseThrow().getSizeBytes())
                .isEqualTo(content.length);
    }

    @Test
    void aLateClientCallbackAndADuplicateEventChangeNothing() throws Exception {
        byte[] content = randomBytes(700);
        var upload = initiate("late-callback.bin", content.length);
        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), content);
        awaitCompleted(upload.fileId());

        var lateCallback = fileService.completeUpload(upload.fileId());
        // Storage delivers events at least once, so the same event may arrive again.
        var key = files.findById(upload.fileId()).orElseThrow().getStorageKey();
        int duplicateEvent = BlobTestSupport.postStorageEvent(appPort, "Bearer " + webhookToken,
                BlobTestSupport.storageEvent("s3:ObjectCreated:Put", storageProperties.bucket(), key));

        assertThat(lateCallback).isInstanceOf(UploadResult.AlreadyCompleted.class);
        assertThat(duplicateEvent).as("status for a duplicate event").isBetween(200, 299);
        var record = files.findById(upload.fileId()).orElseThrow();
        assertThat(record.getStatus()).isEqualTo(FileStatus.COMPLETED);
        assertThat(record.getSizeBytes()).isEqualTo(content.length);
    }

    protected UploadInstruction.DirectUpload initiate(String fileName, long size) {
        return (UploadInstruction.DirectUpload) fileService.initiateUpload(
                strategy(), "user1", fileName, "application/octet-stream", size);
    }

    protected void awaitCompleted(UUID fileId) {
        await().atMost(SERVER_FINDS_OUT_WITHIN).untilAsserted(() ->
                assertThat(files.findById(fileId).orElseThrow().getStatus())
                        .as("status of an uploaded file whose client never called back")
                        .isEqualTo(FileStatus.COMPLETED));
    }

    static byte[] randomBytes(int size) {
        var bytes = new byte[size];
        new Random(11).nextBytes(bytes);
        return bytes;
    }
}
