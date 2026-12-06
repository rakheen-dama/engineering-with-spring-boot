package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class BlobTestSupport {

    private BlobTestSupport() {}

    /** PUTs bytes to a presigned URL the way a browser would, and fails loudly on a non-200. */
    public static HttpResponse<Void> put(String presignedUrl, String contentType, byte[] body)
            throws IOException, InterruptedException {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder()
                    .uri(URI.create(presignedUrl))
                    .header("Content-Type", contentType)
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            assertThat(response.statusCode()).as("PUT to presigned URL").isEqualTo(200);
            return response;
        }
    }

    public static HttpResponse<byte[]> get(String presignedUrl)
            throws IOException, InterruptedException {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder().uri(URI.create(presignedUrl)).GET().build();
            return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        }
    }

    /** Makes a record look old enough for the reconciliation sweep to pick up. */
    public static void backdate(JdbcClient jdbc, UUID fileId, Duration age) {
        int updated = jdbc.sql("""
                        UPDATE files SET created_at = now() - make_interval(mins => :minutes)
                        WHERE id = :id
                        """)
                .param("minutes", (int) age.toMinutes())
                .param("id", fileId)
                .update();
        assertThat(updated).as("backdate should touch exactly one row").isEqualTo(1);
    }
}
