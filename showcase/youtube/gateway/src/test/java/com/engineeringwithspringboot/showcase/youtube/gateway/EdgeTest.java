package com.engineeringwithspringboot.showcase.youtube.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The gateway on a real port, as compose runs it, with a recording stand-in for both services behind it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=gateway", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "GATEWAY_TO_VIDEO_TOKEN=token-video-service", "GATEWAY_TO_PROCESSING_TOKEN=token-processing-service",
        "DEMO_PEOPLE=true"})
abstract class EdgeTest {

    static final Services SERVICES = new Services();
    static final String MARA = "mara";
    static final String INES = "ines";
    static final String CLIP = "6f1c9d3e-2b4a-4c8d-9e0f-1a2b3c4d5e6f";

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("VIDEO_URL", () -> SERVICES.url(Services.VIDEO));
        registry.add("VIDEO_HEALTH_URL", () -> SERVICES.url(Services.VIDEO));
        registry.add("PROCESSING_URL", () -> SERVICES.url(Services.PROCESSING));
        registry.add("PROCESSING_HEALTH_URL", () -> SERVICES.url(Services.PROCESSING));
    }

    @BeforeEach
    void reset() {
        SERVICES.reset();
    }

    /** With a small JSON body unless it is a GET; as nobody when {@code who} is null. */
    HttpRequest.Builder request(String method, String path, String who) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, method.equals("GET") ? BodyPublishers.noBody() : BodyPublishers.ofString("{}"));
        if (!method.equals("GET")) {
            request.header("Content-Type", "application/json");
        }
        return who == null ? request : request.header("X-Acting-As", who);
    }

    HttpResponse<String> get(String path, String who) {
        return send(request("GET", path, who));
    }

    static HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return HTTP.send(request.build(), BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Written to a raw socket, so no client tidies it first. */
    String raw(String requestLine, String... headers) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            var request = requestLine + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n"
                    + String.join("", List.of(headers).stream().map(header -> header + "\r\n").toList()) + "\r\n";
            socket.getOutputStream().write(request.getBytes(UTF_8));
            return new String(socket.getInputStream().readAllBytes(), UTF_8);
        }
    }

    static void assertRefused(HttpResponse<String> response, int status, String code) {
        assertThat(response.body()).contains("\"code\":\"" + code + "\"").contains("\"status\":" + status);
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.headers().firstValue("X-Trace-Id")).isPresent();
    }
}
