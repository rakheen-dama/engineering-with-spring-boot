package com.engineeringwithspringboot.showcase.strava.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** /api/system/health: each service's own readiness, asked with a short deadline, and always a 200. */
class SystemHealthTest extends EdgeTest {

    @Test
    void everythingIsUp() {
        var health = get("/api/system/health", null);

        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).isEqualTo("{\"status\":\"UP\",\"services\":{\"gateway\":\"UP\","
                + "\"activity-service\":\"UP\",\"live-service\":\"UP\",\"leaderboard-service\":\"UP\",\"companions\":\"UP\"}}");
        assertThat(SERVICES.received).extracting(Services.Received::target)
                .containsOnly("/actuator/health/readiness").hasSize(4);
        assertThat(SERVICES.received).allSatisfy(asked -> assertThat(asked.headers().headerNames())
                .doesNotContain("X-Caller-Token", "traceparent"));
    }

    @Test
    void oneThatIsNotReadyIsDown() {
        SERVICES.answer(Services.LIVE, exchange -> Services.json(exchange, 503, "{\"status\":\"OUT_OF_SERVICE\"}"));

        var health = get("/api/system/health", null);

        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"DEGRADED\"", "\"activity-service\":\"UP\"",
                "\"live-service\":\"DOWN\"").doesNotContain("OUT_OF_SERVICE");
    }

    @Test
    void oneThatHasFrozenIsDownAndDoesNotHoldTheAnswerUp() {
        var release = new CountDownLatch(1);
        SERVICES.answer(Services.ACTIVITY, exchange -> {
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        try {
            var started = System.nanoTime();
            var health = get("/api/system/health", null);

            assertThat(health.body()).contains("\"activity-service\":\"DOWN\"", "\"live-service\":\"UP\"");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(8));
        } finally {
            release.countDown();
        }
    }
}
