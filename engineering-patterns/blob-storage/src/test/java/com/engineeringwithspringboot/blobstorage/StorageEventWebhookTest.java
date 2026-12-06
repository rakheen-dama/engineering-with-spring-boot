package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.storage.StorageProperties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;

// POSTs to /storage-events directly, the way RustFS does, to check what the webhook
// accepts. Each test uses a direct-naive upload: its key is outside the subscribed
// prefix, so storage never sends a real event for it and only these POSTs can settle it.
@StorageEventsIntegrationTest
class StorageEventWebhookTest {

    @Autowired FileService fileService;
    @Autowired FileRecordRepository files;
    @Autowired StorageProperties storageProperties;
    @LocalServerPort int appPort;
    @Value("${storage.events.token}") String token;

    @Test
    void anEventWithoutTheTokenIsRejectedAndChangesNothing() throws Exception {
        var file = uploadedButNotCompleted();

        int status = BlobTestSupport.postStorageEvent(appPort, null, created(file.key()));

        assertThat(status).isEqualTo(401);
        assertThat(statusOf(file)).isEqualTo(FileStatus.PENDING);
    }

    @Test
    void anEventWithAWrongTokenIsRejectedAndChangesNothing() throws Exception {
        var file = uploadedButNotCompleted();

        int wrongToken = BlobTestSupport.postStorageEvent(appPort, "Bearer not-the-token", created(file.key()));
        int noScheme = BlobTestSupport.postStorageEvent(appPort, token, created(file.key()));

        assertThat(wrongToken).isEqualTo(401);
        assertThat(noScheme).as("token without the Bearer scheme").isEqualTo(401);
        assertThat(statusOf(file)).isEqualTo(FileStatus.PENDING);
    }

    // The control for the two tests above: the same event with the token does settle it.
    @Test
    void anEventWithTheTokenCompletesTheUpload() throws Exception {
        var file = uploadedButNotCompleted();

        int status = BlobTestSupport.postStorageEvent(appPort, "Bearer " + token, created(file.key()));

        assertThat(status).isEqualTo(204);
        assertThat(statusOf(file)).isEqualTo(FileStatus.COMPLETED);
    }

    // The event is not proof: completeUpload asks storage, which has no such object.
    @Test
    void anEventForBytesThatNeverArrivedChangesNothing() throws Exception {
        var instruction = fileService.initiateUpload("direct-naive", "user1", "ghost.bin",
                "application/octet-stream", 10);
        var key = files.findById(instruction.fileId()).orElseThrow().getStorageKey();

        int status = BlobTestSupport.postStorageEvent(appPort, "Bearer " + token, created(key));

        assertThat(status).isEqualTo(204);
        assertThat(files.findById(instruction.fileId()).orElseThrow().getStatus())
                .isEqualTo(FileStatus.PENDING);
    }

    @Test
    void eventsTheAppDoesNotActOnAreAcknowledged() throws Exception {
        var file = uploadedButNotCompleted();

        int removed = BlobTestSupport.postStorageEvent(appPort, "Bearer " + token,
                BlobTestSupport.storageEvent("s3:ObjectRemoved:Delete", storageProperties.bucket(), file.key()));
        int unknownKey = BlobTestSupport.postStorageEvent(appPort, "Bearer " + token,
                created("evented/" + UUID.randomUUID() + "/nobody.bin"));

        assertThat(removed).isEqualTo(204);
        assertThat(unknownKey).isEqualTo(204);
        assertThat(statusOf(file)).isEqualTo(FileStatus.PENDING);
    }

    @Test
    void aMalformedEventIsABadRequest() throws Exception {
        var auth = "Bearer " + token;

        assertThat(BlobTestSupport.postStorageEvent(appPort, auth, "{not json")).isEqualTo(400);
        assertThat(BlobTestSupport.postStorageEvent(appPort, auth, "{}")).isEqualTo(400);
        assertThat(BlobTestSupport.postStorageEvent(appPort, auth, "null")).isEqualTo(400);
        assertThat(BlobTestSupport.postStorageEvent(appPort, auth,
                "{\"Records\": [{\"eventName\": \"s3:ObjectCreated:Put\"}]}")).isEqualTo(400);
        assertThat(BlobTestSupport.postStorageEvent(appPort, auth,
                "{\"Records\": [{\"eventName\": \"s3:ObjectCreated:Put\", \"s3\": {\"object\": {\"key\": \"%zz\"}}}]}"))
                .as("undecodable key").isEqualTo(400);
    }

    private record UploadedFile(UUID id, String key) {}

    private UploadedFile uploadedButNotCompleted() throws Exception {
        var upload = (UploadInstruction.DirectUpload) fileService.initiateUpload("direct-naive",
                "user1", "webhook.bin", "application/octet-stream", 32);
        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), new byte[32]);
        return new UploadedFile(upload.fileId(),
                files.findById(upload.fileId()).orElseThrow().getStorageKey());
    }

    private FileStatus statusOf(UploadedFile file) {
        return files.findById(file.id()).orElseThrow().getStatus();
    }

    private String created(String key) {
        return BlobTestSupport.storageEvent("s3:ObjectCreated:Put", storageProperties.bucket(), key);
    }
}
