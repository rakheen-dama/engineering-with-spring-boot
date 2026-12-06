package com.engineeringwithspringboot.blobstorage.strategy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.blobstorage.BlobStorageIntegrationTest;
import com.engineeringwithspringboot.blobstorage.BlobTestSupport;
import com.engineeringwithspringboot.blobstorage.FileStatus;
import com.engineeringwithspringboot.blobstorage.UploadContractTest;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import com.engineeringwithspringboot.blobstorage.UploadResult;
import org.junit.jupiter.api.Test;

// When the client does call back, the naive direct upload is correct. Its flaw is the
// client that never does: see DirectNaiveServerLearnsOfUploadTest.
@BlobStorageIntegrationTest
class DirectNaiveUploadStrategyTest extends UploadContractTest {

    @Override
    protected String strategy() {
        return "direct-naive";
    }

    @Override
    protected void transferBytes(UploadInstruction instruction, byte[] content) throws Exception {
        var direct = (UploadInstruction.DirectUpload) instruction;
        BlobTestSupport.put(direct.presignedUrl(), direct.contentType(), content);
    }

    // A presigned PUT cannot limit the body size, so the server must check what arrived.
    @Test
    void uploadLargerThanDeclaredIsRejectedAndDeleted() throws Exception {
        var direct = (UploadInstruction.DirectUpload) fileService.initiateUpload(
                strategy(), "user1", "small.txt", "text/plain", 100);
        BlobTestSupport.put(direct.presignedUrl(), direct.contentType(), new byte[10_000]);

        var result = fileService.completeUpload(direct.fileId());

        assertThat(result).isInstanceOf(UploadResult.Failed.class);
        var record = files.findById(direct.fileId()).orElseThrow();
        assertThat(record.getStatus()).isEqualTo(FileStatus.FAILED);
        assertThat(storage.exists(record.getStorageKey())).as("oversized object deleted").isFalse();
    }

    @Test
    void uploadWithADifferentContentTypeIsRefusedByStorage() {
        var direct = (UploadInstruction.DirectUpload) fileService.initiateUpload(
                strategy(), "user1", "report.pdf", "application/pdf", 4);

        assertThatThrownBy(() -> BlobTestSupport.put(
                direct.presignedUrl(), "application/x-msdownload", new byte[4]))
                .as("Content-Type is part of the signature")
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("PUT to presigned URL");
    }
}
