package com.engineeringwithspringboot.blobstorage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class BlobTestSupport {

    private BlobTestSupport() {}

    /** PUTs bytes to a presigned URL the way a browser would, and fails loudly on a non-200. */
    public static HttpResponse<Void> put(String presignedUrl, String contentType, byte[] body)
            throws IOException, InterruptedException {
        var response = rawPut(presignedUrl, contentType, body);
        assertThat(response.statusCode()).as("PUT to presigned URL").isEqualTo(200);
        return response;
    }

    /** PUTs bytes and returns whatever storage answered, for tests that expect a refusal. */
    public static HttpResponse<Void> rawPut(String url, String contentType, byte[] body)
            throws IOException, InterruptedException {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", contentType)
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            return client.send(request, HttpResponse.BodyHandlers.discarding());
        }
    }

    public static HttpResponse<byte[]> get(String presignedUrl)
            throws IOException, InterruptedException {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder().uri(URI.create(presignedUrl)).GET().build();
            return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        }
    }

    /**
     * POSTs to the app's webhook the way RustFS does. {@code authorization} may be null
     * (no header). Returns the status code.
     */
    public static int postStorageEvent(int appPort, String authorization, String body)
            throws IOException, InterruptedException {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + appPort + "/storage-events"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            if (authorization != null) {
                request.header("Authorization", authorization);
            }
            return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }

    /** The parts of a RustFS bucket event the app reads; RustFS URL-encodes the key. */
    public static String storageEvent(String eventName, String bucket, String key) {
        var encodedKey = URLEncoder.encode(key, StandardCharsets.UTF_8);
        return """
                {"EventName": "%s", "Key": "%s/%s",
                 "Records": [{"eventVersion": "2.1", "eventSource": "rustfs:s3", "eventName": "%s",
                              "s3": {"bucket": {"name": "%s"}, "object": {"key": "%s", "size": 1}}}]}
                """.formatted(eventName, bucket, key, eventName, bucket, encodedKey);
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
