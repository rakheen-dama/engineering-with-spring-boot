package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@BlobStorageIntegrationTest
class ReconciliationServiceTest {

    static final Duration STALE_AFTER = Duration.ofHours(1);

    @Autowired ReconciliationService reconciliation;
    @Autowired FileService fileService;
    @Autowired FileRecordRepository files;
    @Autowired StorageClient storage;
    @Autowired JdbcClient jdbc;

    @Test
    void completesFilesWhoseClientUploadedButNeverCalledBack() throws Exception {
        var direct = (UploadInstruction.DirectUpload) fileService.initiateUpload(
                "direct-naive", "user1", "orphan.txt", "text/plain", 100);
        BlobTestSupport.put(direct.presignedUrl(), direct.contentType(), new byte[100]);
        BlobTestSupport.backdate(jdbc, direct.fileId(), STALE_AFTER.plusMinutes(1));

        var result = reconciliation.reconcile(STALE_AFTER);

        assertThat(result.completed()).isGreaterThanOrEqualTo(1);
        assertThat(files.findById(direct.fileId()).orElseThrow().getStatus())
                .isEqualTo(FileStatus.COMPLETED);
    }

    @Test
    void failsFilesThatWereNeverUploaded() {
        var instruction = fileService.initiateUpload(
                "direct-naive", "user1", "abandoned.txt", "text/plain", 100);
        BlobTestSupport.backdate(jdbc, instruction.fileId(), STALE_AFTER.plusMinutes(1));

        var result = reconciliation.reconcile(STALE_AFTER);

        assertThat(result.failed()).isGreaterThanOrEqualTo(1);
        assertThat(files.findById(instruction.fileId()).orElseThrow().getStatus())
                .isEqualTo(FileStatus.FAILED);
    }

    @Test
    void leavesRecentPendingFilesAlone() {
        var instruction = fileService.initiateUpload(
                "direct-naive", "user1", "in-flight.txt", "text/plain", 100);

        reconciliation.reconcile(STALE_AFTER);

        assertThat(files.findById(instruction.fileId()).orElseThrow().getStatus())
                .isEqualTo(FileStatus.PENDING);
    }

    // Uploaded parts are stored until the multipart upload is aborted.
    @Test
    void abortsTheUploadedPartsOfAnAbandonedMultipartUpload() throws Exception {
        var multipart = (UploadInstruction.MultipartUpload) fileService.initiateUpload(
                "multipart", "user1", "half.bin", "application/octet-stream", 100);
        BlobTestSupport.put(multipart.partUrls().getFirst().presignedUrl(),
                "application/octet-stream", new byte[100]);
        var key = files.findById(multipart.fileId()).orElseThrow().getStorageKey();
        assertThat(storage.multipartUploadsInProgress(key)).containsExactly(multipart.uploadId());
        BlobTestSupport.backdate(jdbc, multipart.fileId(), STALE_AFTER.plusMinutes(1));

        reconciliation.reconcile(STALE_AFTER);

        assertThat(files.findById(multipart.fileId()).orElseThrow().getStatus())
                .isEqualTo(FileStatus.FAILED);
        assertThat(storage.multipartUploadsInProgress(key)).isEmpty();
    }
}
