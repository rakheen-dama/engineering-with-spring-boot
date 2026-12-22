package com.engineeringwithspringboot.showcase.strava.activity;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.activity.support.ActivityTest;
import com.engineeringwithspringboot.showcase.strava.activity.support.Api;
import com.engineeringwithspringboot.showcase.strava.activity.support.Recording;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** What leaves for Jaeger: what people asked for and the events that came of it, without the jobs, secrets and places. */
@DirtiesContext
class TracesTest extends ActivityTest {

    private static final StringBuffer RECEIVED = new StringBuffer();       // protobuf has its texts as they are
    private static final HttpServer JAEGER = jaeger();

    @DynamicPropertySource
    static void traced(DynamicPropertyRegistry registry) {
        registry.add("management.tracing.export.enabled", () -> "true");
        registry.add("TRACING_SAMPLING", () -> "1.0");
        registry.add("OTLP_TRACES_ENDPOINT", () -> "http://127.0.0.1:" + JAEGER.getAddress().getPort() + "/v1/traces");
    }

    @AfterAll
    static void stop() {
        JAEGER.stop(0);
    }

    @Test
    void requestsAreTracedJobsAndSecretsAreNot() {
        var ada = athlete();
        var run = Recording.run(1, 10, hoursAgo(1));
        api.save(ada, run);
        await("the event").atMost(Duration.ofSeconds(30)).until(() -> RECEIVED.indexOf("send fellmark.activities") >= 0);
        api.get(ada, "/api/friends").ok();
        await("the last request").atMost(Duration.ofSeconds(30)).until(() -> RECEIVED.indexOf("/api/friends") >= 0);
        assertThat(RECEIVED).contains("/api/athletes/{athleteId}/activities/{activityId}/points/{first}");
        assertThat(RECEIVED.toString().toLowerCase()).doesNotContain("task ", "/actuator", Api.GATEWAY, String.valueOf(run.lat()[5]));
    }

    private static HttpServer jaeger() {
        try {
            var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/v1/traces", exchange -> {
                var body = exchange.getRequestBody().readAllBytes();
                if ("gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"))) {
                    body = new GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes();
                }
                RECEIVED.append(new String(body, ISO_8859_1));
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
