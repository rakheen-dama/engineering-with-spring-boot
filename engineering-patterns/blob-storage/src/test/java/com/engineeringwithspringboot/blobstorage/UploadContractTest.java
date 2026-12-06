package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.util.Random;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BlobStorageIntegrationTest
public abstract class UploadContractTest {

    static final int CONCURRENT_UPLOADS = 50;

    @Autowired protected FileService fileService;
    @Autowired protected FileRecordRepository files;
    @Autowired protected StorageClient storage;

    protected abstract String strategy();

    protected abstract void transferBytes(UploadInstruction instruction, byte[] content) throws Exception;

    @Test
    void uploadProducesCorrectMetadataAndStorageState() throws Exception {
        byte[] content = randomBytes(2048);

        var instruction = fileService.initiateUpload(strategy(), "user1",
                "test.pdf", "application/pdf", content.length);
        transferBytes(instruction, content);
        var result = fileService.completeUpload(instruction.fileId());

        assertThat(result).isInstanceOf(UploadResult.Completed.class);

        var metadata = files.findById(instruction.fileId()).orElseThrow();
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(metadata.getStatus()).isEqualTo(FileStatus.COMPLETED);
            softly.assertThat(metadata.getSizeBytes()).isEqualTo(content.length);
            softly.assertThat(metadata.getStorageKey()).isNotBlank();
        });

        byte[] stored = storage.download(metadata.getStorageKey());
        assertThat(stored).isEqualTo(content);
    }

    @Test
    void completingAnAlreadyCompletedUploadIsIdempotent() throws Exception {
        byte[] content = randomBytes(512);

        var instruction = fileService.initiateUpload(strategy(), "user1",
                "idempotent.txt", "text/plain", content.length);
        transferBytes(instruction, content);

        var first = fileService.completeUpload(instruction.fileId());
        var second = fileService.completeUpload(instruction.fileId());

        assertThat(first).isInstanceOf(UploadResult.Completed.class);
        assertThat(second).isInstanceOf(UploadResult.AlreadyCompleted.class);
    }

    @Test
    void concurrentUploadsAllSucceed() throws Exception {
        byte[] content = randomBytes(512);

        var outcomes = Race.run(CONCURRENT_UPLOADS, i -> {
            try {
                var instruction = fileService.initiateUpload(strategy(), "user-" + i,
                        "file-" + i + ".txt", "text/plain", content.length);
                transferBytes(instruction, content);
                return fileService.completeUpload(instruction.fileId());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        long completed = Race.values(outcomes).stream()
                .filter(r -> r instanceof UploadResult.Completed)
                .count();

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(Race.failures(outcomes))
                    .as("no uploads should fail")
                    .isZero();
            softly.assertThat(completed)
                    .as("all uploads should complete")
                    .isEqualTo(CONCURRENT_UPLOADS);
        });
    }

    static byte[] randomBytes(int size) {
        var bytes = new byte[size];
        new Random(42).nextBytes(bytes);
        return bytes;
    }
}
