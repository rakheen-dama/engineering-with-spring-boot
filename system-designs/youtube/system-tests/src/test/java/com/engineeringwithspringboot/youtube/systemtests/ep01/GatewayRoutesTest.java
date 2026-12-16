package com.engineeringwithspringboot.youtube.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The internal API ({@code /internal/**}, for processing-service) is closed twice: the gateway routes
 * {@code /videos/**} only, and no spelling of a path under it reaches the internal API (sent over a raw socket, so the
 * client doesn't normalize the path); and video-service itself refuses callers without processing-service's token.
 * What processing publishes can only name paths under the video's own media.
 */
class GatewayRoutesTest extends SystemTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/videos/../internal/stats",
            "/videos/%2e%2e/internal/stats",
            "/videos/%2E%2E%2Finternal%2Fstats",
            "/videos/..%2Finternal/stats",
            "/videos;/../internal/stats",
            "/videos/..;/internal/stats",
            "/videos/%252e%252e/internal/stats",
            "/internal/stats"})
    void noPathUnderVideosReachesTheInternalApi(String path) throws IOException {
        // With the token, as if the gateway forwarded a caller's header: the route must not reach /internal at all.
        var response = get(system.uri(Service.GATEWAY).getPort(), path,
                "Authorization: Bearer " + SystemUnderTest.INTERNAL_TOKEN);

        assertThat(response).as("GET %s through the gateway", path).doesNotContain("metadataReads");
    }

    @org.junit.jupiter.api.Test
    void theCheckWouldSeeTheInternalApi() throws IOException {
        // The control: straight to video-service with processing-service's token, the same request answers.
        assertThat(get(system.uri(Service.VIDEO).getPort(), "/internal/stats",
                "Authorization: Bearer " + SystemUnderTest.INTERNAL_TOKEN)).contains("metadataReads");
    }

    @org.junit.jupiter.api.Test
    void theInternalApiRefusesCallersWithoutTheToken() throws IOException {
        assertThat(get(system.uri(Service.VIDEO).getPort(), "/internal/stats")).startsWith("HTTP/1.1 401");
        assertThat(get(system.uri(Service.VIDEO).getPort(), "/internal/stats", "Authorization: Bearer guess"))
                .startsWith("HTTP/1.1 401");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../other/master.m3u8", "360p/../../x.m3u8", "/etc/passwd", "http://evil.example/x.m3u8", ".."})
    void publishedMediaPathsMustStayUnderTheVideo(String path) {
        var status = org.springframework.web.client.RestClient.create(system.uri(Service.VIDEO).toString()).put()
                .uri("/internal/videos/{id}/media", java.util.UUID.randomUUID())
                .header("Authorization", "Bearer " + SystemUnderTest.INTERNAL_TOKEN)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body("""
                        {"kind":"abr","durationSeconds":1,"master":"%s","variants":[]}""".formatted(path))
                .exchange((request, response) -> response.getStatusCode().value());

        assertThat(status).as("publishing master path %s", path).isEqualTo(400);
    }

    private static String get(int port, String path, String... headers) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            var extra = new StringBuilder();
            for (var header : headers) {
                extra.append(header).append("\r\n");
            }
            socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                    + extra + "\r\n").getBytes(StandardCharsets.US_ASCII));
            try (InputStream in = socket.getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }
}
