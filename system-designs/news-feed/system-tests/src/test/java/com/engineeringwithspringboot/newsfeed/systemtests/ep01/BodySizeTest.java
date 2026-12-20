package com.engineeringwithspringboot.newsfeed.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The gateway passes no large body on, whether it says how long it is or not. */
class BodySizeTest extends SystemTest {

    private static final byte[] LARGE = new byte[100_000];
    private static final byte[] SMALL = "{\"content\":\"hello\"}".getBytes();

    @ParameterizedTest
    @ValueSource(strings = {"POST /posts", "PUT /posts/some-post", "PUT /users/bob/follow"})
    void aBodyOfUnknownLengthIsRefused(String request) throws Exception {
        assertThat(send(request, BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(LARGE)))).isEqualTo(411);
        assertThat(send(request, BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(SMALL)))).isEqualTo(411);
    }

    @Test
    void aBodyThatSaysItIsTooLargeIsRefused() throws Exception {
        assertThat(send("POST /posts", BodyPublishers.ofByteArray(LARGE))).isEqualTo(413);
        assertThat(send("POST /posts", BodyPublishers.ofByteArray(SMALL))).isEqualTo(201);
    }

    private int send(String request, BodyPublisher body) throws IOException, InterruptedException {
        var parts = request.split(" ");
        try (var http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(system.uri(Service.GATEWAY).resolve(parts[1]))
                    .version(HttpClient.Version.HTTP_1_1).timeout(Duration.ofSeconds(20))
                    .header("X-User-Id", "ada").header("Content-Type", "application/json")
                    .method(parts[0], body).build(), BodyHandlers.discarding()).statusCode();
        }
    }
}
