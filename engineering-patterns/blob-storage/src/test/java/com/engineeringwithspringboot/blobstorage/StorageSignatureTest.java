package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.blobstorage.storage.StorageClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

// Presigned URLs are only safe if storage checks the signature. These tests prove the
// storage server under test really does, so the Content-Type test in
// DirectNaiveUploadStrategyTest cannot pass on a server that accepts anything.
@BlobStorageIntegrationTest
class StorageSignatureTest {

    @Autowired StorageClient storage;

    @Test
    void aPresignedUrlWithATamperedSignatureIsRefused() throws Exception {
        var key = "signature-test/tampered.bin";
        var url = storage.presignedUploadUrl(key, "application/octet-stream",
                FileUploadStrategy.UPLOAD_URL_TTL);

        var response = BlobTestSupport.rawPut(tamperSignature(url), "application/octet-stream", new byte[8]);

        assertThat(response.statusCode()).as("PUT with a tampered signature").isEqualTo(403);
        assertThat(storage.exists(key)).as("nothing was stored").isFalse();
    }

    @Test
    void anUnsignedPutIsRefused() throws Exception {
        var key = "signature-test/unsigned.bin";
        var url = storage.presignedUploadUrl(key, "application/octet-stream",
                FileUploadStrategy.UPLOAD_URL_TTL);
        var unsigned = url.substring(0, url.indexOf('?'));

        var response = BlobTestSupport.rawPut(unsigned, "application/octet-stream", new byte[8]);

        assertThat(response.statusCode()).as("anonymous PUT").isEqualTo(403);
        assertThat(storage.exists(key)).as("nothing was stored").isFalse();
    }

    @Test
    void theUntamperedUrlIsAccepted() throws Exception {
        var key = "signature-test/genuine.bin";
        var url = storage.presignedUploadUrl(key, "application/octet-stream",
                FileUploadStrategy.UPLOAD_URL_TTL);

        BlobTestSupport.put(url, "application/octet-stream", new byte[8]);

        assertThat(storage.exists(key)).isTrue();
    }

    // Flips the last hex digit of X-Amz-Signature: same length, different value.
    private static String tamperSignature(String url) {
        var marker = "X-Amz-Signature=";
        int start = url.indexOf(marker) + marker.length();
        int end = url.indexOf('&', start) < 0 ? url.length() : url.indexOf('&', start);
        char last = url.charAt(end - 1);
        char flipped = last == '0' ? '1' : '0';
        return url.substring(0, end - 1) + flipped + url.substring(end);
    }
}
