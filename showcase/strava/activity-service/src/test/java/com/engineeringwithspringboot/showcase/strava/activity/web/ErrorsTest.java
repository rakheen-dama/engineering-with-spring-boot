package com.engineeringwithspringboot.showcase.strava.activity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused.Code;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/** The doors: known callers on their own paths only, plain paths, and an error with a code for everything. */
@ExtendWith(OutputCaptureExtension.class)
class ErrorsTest extends ActivityTest {

    private static final String GATEWAY = Api.GATEWAY;

    @LocalManagementPort
    int managementPort;

    @Test
    void knownCallersOnTheirOwnPathsOnly() {
        assertThat(get(managementPort, "/actuator/health/readiness", null).getBody()).contains("\"status\":\"UP\"");
        assertThat(get(managementPort, "/actuator/prometheus", null).getBody()).contains("hikaricp", "api_requests_refused");
        assertThat(get(port, "/actuator/health", GATEWAY).getStatusCode().value()).as("the actuator is on its own port only").isEqualTo(403);
        assertThat(get(port, "/api/people", null).getBody()).contains("\"code\":\"caller-unknown\"", "\"status\":401");
        assertThat(get(port, "/api/people", "a-token-that-nobody-has").getBody()).contains("\"code\":\"caller-unknown\"");
        assertThat(get(port, "/", GATEWAY).getBody()).contains("\"code\":\"caller-not-allowed\"");
        assertThat(get(port, "/v3/api-docs", GATEWAY).getBody()).contains("\"openapi\"");
    }

    @Test
    void everythingHasACode() {
        var ada = athlete();
        api.get(ada, "/api/no-such-thing").isProblem(404, "not-found");
        api.send("POST", ada, "/api/feed", "{}").isProblem(405, "method-not-allowed");
        api.send("PUT", ada, "/api/athletes/" + ada, "name=Ada", "Content-Type", "text/plain").isProblem(415, "unsupported-media-type");
        api.get(ada, "/api/feed;x=1").isProblem(400, "path-not-plain");
        api.get(ada, "/api/%2e%2e/feed").isProblem(400, "path-not-plain");
        api.get(ada, "/api/athletes%2F" + ada).isProblem(400, "invalid-request");
        api.send("GET", ada, "/api/feed", null, "X-Long", "x".repeat(20_000)).isProblem(431, "headers-too-large");
        var refused = api.get(ada, "/api/feed?limit=somebodys-secret");
        assertThat(refused.body().toString()).doesNotContain("somebodys-secret", "/api/feed");
    }

    /** A phone that loses its signal in the middle of an upload is nobody's fault: no line in the log for it, and nothing kept of it. */
    @Test
    void anUploadThatBreaksOffIsNoWarning(CapturedOutput output) throws Exception {
        var ada = athlete();
        var id = new UUID(System.currentTimeMillis() << 16 | 0x7000, 0x8000_0000_0000_0001L);
        for (int i = 0; i < 3; i++) {
            try (var phone = new Socket()) {
                phone.connect(new InetSocketAddress("127.0.0.1", port));
                phone.getOutputStream().write(("PUT /api/athletes/" + ada + "/activities/" + id + "/points/0 HTTP/1.1\r\nHost: a\r\n"
                        + "X-Caller-Token: " + GATEWAY + "\r\nX-Athlete-Id: " + ada + "\r\nContent-Type: application/json\r\n"
                        + "Content-Length: 34000\r\n\r\n{\"lat\":[" + "1,".repeat(3_000)).getBytes(StandardCharsets.US_ASCII));
                phone.getOutputStream().flush();
                Thread.sleep(200);
                phone.setSoLinger(true, 0);                                  // a reset, as from a phone that is gone
            }
        }
        api.get(ada, "/api/feed").ok();
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(3))
                .until(() -> output.getAll().lines().noneMatch(line -> line.contains(" WARN ") && line.contains("ApiErrors")));
        assertThat(chunks(ada)).isZero();
    }

    /** contracts/README.md, "Error codes": the same status and the same words. */
    @Test
    void theCodesAreTheContracts() throws IOException {
        var listed = new HashMap<String, String>();
        Pattern.compile("^\\| `([a-z-]+)` \\| ([45]\\d\\d) \\| [^|]+ \\| ([^|]+) \\|", Pattern.MULTILINE)
                .matcher(Files.readString(Path.of("../contracts/README.md"))).results().forEach(m -> listed.put(m.group(1), m.group(2) + " " + m.group(3)));
        for (var code : Code.values()) {
            assertThat(listed.get(code.key())).as(code.key()).startsWith(code.status().value() + " " + code.text());
        }
    }

    private static ResponseEntity<String> get(int port, String path, String token) {
        return RestClient.create("http://127.0.0.1:" + port).get().uri(path)
                .headers(h -> {
                    if (token != null) {
                        h.set("X-Caller-Token", token);
                    }
                })
                .retrieve().onStatus(s -> true, (request, response) -> { }).toEntity(String.class);
    }
}
