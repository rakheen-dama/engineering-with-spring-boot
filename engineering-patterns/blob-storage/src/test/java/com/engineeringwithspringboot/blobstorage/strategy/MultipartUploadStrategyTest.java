package com.engineeringwithspringboot.blobstorage.strategy;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.BlobStorageIntegrationTest;
import com.engineeringwithspringboot.blobstorage.BlobTestSupport;
import com.engineeringwithspringboot.blobstorage.CompletedPart;
import com.engineeringwithspringboot.blobstorage.FileStatus;
import com.engineeringwithspringboot.blobstorage.UploadContractTest;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import com.engineeringwithspringboot.blobstorage.UploadResult;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

@BlobStorageIntegrationTest
class MultipartUploadStrategyTest extends UploadContractTest {

    @Override
    protected String strategy() {
        return "multipart";
    }

    @Override
    protected void transferBytes(UploadInstruction instruction, byte[] content) throws Exception {
        var multipart = (UploadInstruction.MultipartUpload) instruction;
        var completedParts = new ArrayList<CompletedPart>();
        int partSize = (int) MultipartUploadStrategy.PART_SIZE;

        for (var part : multipart.partUrls()) {
            int from = (part.partNumber() - 1) * partSize;
            int to = Math.min(from + partSize, content.length);
            var response = BlobTestSupport.put(part.presignedUrl(), "application/octet-stream",
                    Arrays.copyOfRange(content, from, to));
            var etag = response.headers().firstValue("ETag").orElseThrow();
            completedParts.add(new CompletedPart(part.partNumber(), etag));
        }
        fileService.completeMultipartUpload(multipart.fileId(), multipart.uploadId(), completedParts);
    }

    // The contract tests use small files, which fit in one part. This one does not.
    @Test
    void fileLargerThanOnePartIsSplitAndReassembledInOrder() throws Exception {
        byte[] content = new byte[(int) (2 * MultipartUploadStrategy.PART_SIZE + 1024 * 1024)];
        new Random(7).nextBytes(content);

        var instruction = (UploadInstruction.MultipartUpload) fileService.initiateUpload(
                strategy(), "user1", "video.mp4", "video/mp4", content.length);
        assertThat(instruction.partUrls()).hasSize(3);

        transferBytes(instruction, content);
        var result = fileService.completeUpload(instruction.fileId());

        assertThat(result).isInstanceOf(UploadResult.Completed.class);
        var record = files.findById(instruction.fileId()).orElseThrow();
        assertThat(record.getStatus()).isEqualTo(FileStatus.COMPLETED);
        assertThat(record.getSizeBytes()).isEqualTo(content.length);
        assertThat(storage.download(record.getStorageKey())).isEqualTo(content);
    }
}
