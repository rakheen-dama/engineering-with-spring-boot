package com.engineeringwithspringboot.topk.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Http;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * What players and readers are told when something goes wrong: enough to know what to do (send again, read later),
 * nothing about what is behind the gateway (hosts, ports, internal paths). And a request is refused for its size
 * while it is read, not after it has been read whole.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ErrorResponsesTest extends SystemTest {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Http.CONNECT).build();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Test
    @Order(1)
    void aBatchOverTenThousandViewsIsRefused() throws Exception {
        var body = new StringBuilder("[");
        for (int i = 0; i <= 10_000; i++) {
            body.append(i == 0 ? "" : ",").append("{\"videoId\":\"v\",\"viewerId\":\"u").append(i).append("\"}");
        }
        var response = post(body.append(']').toString());
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("at most 10000 views");
    }

    @Test
    @Order(1)
    void aMisspelledFieldIsRefusedNotIgnored() throws Exception {
        // viewedAT: ignored, the view would be counted at "now" instead of when it happened.
        var response = post("{\"videoId\":\"v\",\"viewerId\":\"u\",\"viewedAT\":\"2026-11-30T23:00:00Z\"}");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("viewedAT");
    }

    @Test
    @Order(1)
    void aRequestWithoutAnIdempotencyKeyIsRefused() throws Exception {
        // Without a key, a resend after a lost 202 (or an uncertain commit) would count the views twice.
        var response = post("{\"videoId\":\"v\",\"viewerId\":\"u\"}", null);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).as("the detail names the header").contains("Idempotency-Key");
    }

    @Test
    @Order(2)
    void aBodyOverTheSizeLimitIsRefusedWhileItIsRead() throws Exception {
        var response = post("[{\"videoId\":\"v\",\"viewerId\":\"" + "u".repeat(5 * 1024 * 1024) + "\"}]");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).as("the detail names the size limit").contains("larger than");
    }

    @Test
    @Order(4)
    void anUnreachableCounterServiceIsNotDescribedToReaders() {
        send(views("v-a", 1, Instant.parse("2026-11-30T23:30:00Z")));
        system.stop(Service.COUNTER);
        var response = api.topK("hour", 5);
        assertThat(response.status()).isEqualTo(503);
        assertThat(response.body().toString()).as("no internal host, port or path")
                .doesNotContain("127.0.0.1", "internal", "counter-service:", "I/O error");
    }

    @Test
    @Order(3)
    void counterServiceRefusesANonPositiveK() throws Exception {
        for (var path : java.util.List.of("/internal/top-k?window=hour&k=0", "/internal/explain?window=hour&k=0")) {
            var request = HttpRequest.newBuilder(URI.create(system.uri(Service.COUNTER) + path))
                    .timeout(Http.READ).GET().build();
            assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).as(path).isEqualTo(400);
        }
    }

    /** Posts views with a fresh {@code Idempotency-Key}, so each case is refused for what it tests, not the key. */
    private HttpResponse<String> post(String json) throws Exception {
        return post(json, UUID.randomUUID().toString());
    }

    private HttpResponse<String> post(String json, String idempotencyKey) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(system.uri(Service.GATEWAY) + "/v1/views"))
                .timeout(Http.READ).header("Content-Type", "application/json");
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return http.send(request.POST(HttpRequest.BodyPublishers.ofString(json)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
