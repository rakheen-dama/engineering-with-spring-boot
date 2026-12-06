package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

// Every upload strategy must leave the database and storage in agreement.
//
// The rules check state (status, size, stored bytes), not which caller settled the
// record first. With storage events on, the event can settle a file before the
// client's callback arrives; the callback then gets AlreadyCompleted. Both answers
// mean "the file is recorded", and the client API returns 200 for both.
//
// Subclasses choose their test context: @BlobStorageIntegrationTest, or
// @StorageEventsIntegrationTest for strategies that rely on storage events.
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

        assertThat(result).as("the client's callback sees a recorded file")
                .isInstanceOfAny(UploadResult.Completed.class, UploadResult.AlreadyCompleted.class);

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
        var afterFirst = files.findById(instruction.fileId()).orElseThrow();
        var second = fileService.completeUpload(instruction.fileId());
        var afterSecond = files.findById(instruction.fileId()).orElseThrow();

        assertThat(first)
                .isInstanceOfAny(UploadResult.Completed.class, UploadResult.AlreadyCompleted.class);
        assertThat(second).isInstanceOf(UploadResult.AlreadyCompleted.class);
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(afterSecond.getStatus()).isEqualTo(FileStatus.COMPLETED);
            softly.assertThat(afterSecond.getSizeBytes()).isEqualTo(content.length);
            softly.assertThat(afterSecond.getUpdatedAt())
                    .as("the second call must not write")
                    .isEqualTo(afterFirst.getUpdatedAt());
        });
    }

    @Test
    void concurrentUploadsAllSucceed() throws Exception {
        byte[] content = randomBytes(512);

        var outcomes = Race.run(CONCURRENT_UPLOADS, i -> {
            try {
                var instruction = fileService.initiateUpload(strategy(), "user-" + i,
                        "file-" + i + ".txt", "text/plain", content.length);
                transferBytes(instruction, content);
                fileService.completeUpload(instruction.fileId());
                return instruction.fileId();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        List<UUID> fileIds = Race.values(outcomes);
        var records = files.findAllById(fileIds);

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(Race.failures(outcomes))
                    .as("no uploads should fail")
                    .isZero();
            softly.assertThat(records)
                    .as("every upload has a record")
                    .hasSize(CONCURRENT_UPLOADS);
            softly.assertThat(records)
                    .as("every record is COMPLETED with the uploaded size")
                    .allSatisfy(r -> {
                        assertThat(r.getStatus()).isEqualTo(FileStatus.COMPLETED);
                        assertThat(r.getSizeBytes()).isEqualTo(content.length);
                    });
        });
    }

    static byte[] randomBytes(int size) {
        var bytes = new byte[size];
        new Random(42).nextBytes(bytes);
        return bytes;
    }
}
