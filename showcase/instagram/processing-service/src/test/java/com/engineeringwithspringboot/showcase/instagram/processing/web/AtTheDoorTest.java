package com.engineeringwithspringboot.showcase.instagram.processing.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.processing.support.Api;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Films;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Who gets in, before anything else is looked at (contracts/README.md). Nothing behind the service is there. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=processing-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false", "LOG_FORMAT=", "TEMPORAL_ADDRESS=127.0.0.1:1", "POST_URL=http://127.0.0.1:1", "PRLIMIT=", "CHOOM=",
        "WORK_DIR=build/work-door",
        "PROCESSING_STORAGE_SECRET=test-storage-secret",
        "GATEWAY_TO_PROCESSING_TOKEN=test-token-gateway",
        "STORAGE_EVENTS_TOKEN=test-token-of-storage",
        "PROCESSING_TO_POST_TOKEN=test-token-at-post-service"})
class AtTheDoorTest {

    @DynamicPropertySource
    static void tools(DynamicPropertyRegistry registry) {
        registry.add("FFMPEG", () -> Films.tool("ffmpeg"));
        registry.add("FFPROBE", () -> Films.tool("ffprobe"));
    }

    @LocalServerPort
    int port;
    private Api api;

    @BeforeEach
    void connect() {
        api = new Api(port);
    }

    @Test
    void nobodyWithoutATokenAndNobodyWhereTheyDontBelong() {
        isProblem(api.send("GET", null, "ana", "/api/anything", null), 401, "caller-unknown");
        isProblem(api.send("GET", "not-a-token-of-anybody", "ana", "/api/anything", null), 401, "caller-unknown");
        isProblem(api.send("GET", "test-token-of-storage", "ana", "/api/anything", null), 403, "caller-not-allowed");
        isProblem(api.send("GET", "test-token-of-storage", null, "/storage-events", null), 405, "method-not-allowed");
        isProblem(api.get(null, "/storage-events"), 403, "caller-not-allowed");
        isProblem(api.get("ana", "/internal/anything"), 403, "caller-not-allowed");
        isProblem(api.get("ana", "/actuator/health"), 403, "caller-not-allowed");
        isProblem(api.get("ana", "/api/anything"), 404, "not-found");
    }

    @Test
    void onlyPlainPaths() {
        isProblem(api.get("ana", "/api/../internal/x"), 400, "path-not-plain");
        isProblem(api.get("ana", "/api/;x=1/internal"), 400, "path-not-plain");
        isProblem(api.get("ana", "/api/%2e%2e/internal"), 400, "path-not-plain");
        isProblem(api.get("ana", "/api/a%2fb"), 400, "invalid-request");
    }

    @Test
    void onlySmallBodies() {
        isProblem(api.post("ana", "/api/anything", "\"" + "x".repeat(16 * 1024) + "\""), 413, "body-too-large");
    }

    @Test
    void theDocsAreThere() {
        var docs = api.get(null, "/v3/api-docs");
        assertThat(docs.status()).isEqualTo(200);
        assertThat(docs.body().path("paths").propertyNames()).containsExactly("/api/drafts/{draftId}/steps");
    }

    @Test
    void withoutTemporalItSaysSo() {
        var steps = api.get("ana", "/api/drafts/68b01820-e322-8411-a35b-786c75cc72bc/steps");
        isProblem(steps, 503, "temporal-unavailable");
        assertThat(steps.headers().firstValue("Retry-After")).contains("1");
        isProblem(api.get("ana", "/api/drafts/not-an-id/steps"), 400, "invalid-request");
        isProblem(api.get(null, "/api/drafts/68b01820-e322-8411-a35b-786c75cc72bc/steps"), 400, "invalid-request");
    }

    private static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
    }
}
