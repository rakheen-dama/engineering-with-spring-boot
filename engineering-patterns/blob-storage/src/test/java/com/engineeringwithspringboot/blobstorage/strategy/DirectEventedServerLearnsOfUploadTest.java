package com.engineeringwithspringboot.blobstorage.strategy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.blobstorage.BlobTestSupport;
import com.engineeringwithspringboot.blobstorage.FileStatus;
import com.engineeringwithspringboot.blobstorage.ServerLearnsOfUploadContractTest;
import com.engineeringwithspringboot.blobstorage.UploadResult;
import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class DirectEventedServerLearnsOfUploadTest extends ServerLearnsOfUploadContractTest {

    @Autowired StorageClient storage;

    @Override
    protected String strategy() {
        return "direct-evented";
    }

    // The event only names the key; the size check still happens against storage.
    @Test
    void anOversizedUploadIsRejectedWithoutAClientCallback() throws Exception {
        var upload = initiate("small.txt", 100);
        BlobTestSupport.put(upload.presignedUrl(), upload.contentType(), new byte[10_000]);

        await().atMost(SERVER_FINDS_OUT_WITHIN).untilAsserted(() ->
                assertThat(files.findById(upload.fileId()).orElseThrow().getStatus())
                        .isEqualTo(FileStatus.FAILED));
        // settle() marks the record FAILED (its own commit) before it deletes the object,
        // and that runs on the storage-event thread, so wait for the delete too.
        var key = files.findById(upload.fileId()).orElseThrow().getStorageKey();
        await().atMost(SERVER_FINDS_OUT_WITHIN).untilAsserted(() ->
                assertThat(storage.exists(key)).as("oversized object deleted").isFalse());
    }

    // Events must not settle what isn't there. No bytes means no object, so storage
    // has nothing to report and the record waits for the reconciliation sweep.
    // Holding for a few seconds is the only way to observe "nothing happened"; it is
    // not a sleep to make a race appear.
    @Test
    void anUploadWhoseBytesNeverArriveStaysPending() {
        var upload = initiate("never-sent.bin", 100);

        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(files.findById(upload.fileId()).orElseThrow().getStatus())
                        .as("status of an upload whose bytes never arrived")
                        .isEqualTo(FileStatus.PENDING));
        assertThat(fileService.completeUpload(upload.fileId()))
                .isInstanceOf(UploadResult.NotYetUploaded.class);
    }
}
