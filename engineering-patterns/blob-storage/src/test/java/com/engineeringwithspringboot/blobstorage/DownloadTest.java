package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@BlobStorageIntegrationTest
class DownloadTest {

    @Autowired FileService fileService;

    @Test
    void presignedDownloadUrlServesCorrectContent() throws Exception {
        byte[] content = randomBytes(4096, 99);
        var instruction = fileService.initiateUpload("proxy", "dl-user",
                "download-me.bin", "application/octet-stream", content.length);
        fileService.uploadBytes(instruction.fileId(),
                new ByteArrayInputStream(content), content.length);
        fileService.completeUpload(instruction.fileId());

        var response = BlobTestSupport.get(
                fileService.downloadUrl(instruction.fileId(), Duration.ofMinutes(5)));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(content);
    }

    @Test
    void presignedDownloadUrlServesCorrectContentForDirectUpload() throws Exception {
        byte[] content = randomBytes(2048, 77);
        var direct = (UploadInstruction.DirectUpload) fileService.initiateUpload("direct-naive",
                "dl-user", "direct-download.bin", "application/octet-stream", content.length);
        BlobTestSupport.put(direct.presignedUrl(), direct.contentType(), content);
        fileService.completeUpload(direct.fileId());

        var response = BlobTestSupport.get(
                fileService.downloadUrl(direct.fileId(), Duration.ofMinutes(5)));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(content);
    }

    @Test
    void noDownloadUrlForAFileThatIsNotUploadedYet() {
        var instruction = fileService.initiateUpload("direct-naive", "dl-user",
                "not-yet.bin", "application/octet-stream", 10);

        assertThatThrownBy(() -> fileService.downloadUrl(instruction.fileId(), Duration.ofMinutes(5)))
                .isInstanceOf(IllegalStateException.class);
    }

    static byte[] randomBytes(int size, long seed) {
        var bytes = new byte[size];
        new Random(seed).nextBytes(bytes);
        return bytes;
    }
}
