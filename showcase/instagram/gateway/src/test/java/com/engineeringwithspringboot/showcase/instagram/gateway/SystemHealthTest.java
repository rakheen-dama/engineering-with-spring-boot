package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Locale;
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
                + "\"post-service\":\"UP\",\"follow-service\":\"UP\",\"feed-api\":\"UP\",\"feed-worker\":\"UP\",\"processing-service\":\"UP\"}}");
        assertThat(SERVICES.received).extracting(Services.Received::target)
                .containsOnly("/actuator/health/readiness").hasSize(5);
        assertThat(SERVICES.received).allSatisfy(asked -> assertThat(asked.headers().headerNames())
                .map(name -> name.toLowerCase(Locale.ROOT)).doesNotContain("x-caller-token", "traceparent"));
    }

    @Test
    void oneThatIsNotReadyIsDown() {
        SERVICES.answer(Services.FOLLOW, exchange -> Services.json(exchange, 503, "{\"status\":\"OUT_OF_SERVICE\"}"));

        var health = get("/api/system/health", null);

        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"DEGRADED\"", "\"post-service\":\"UP\"",
                "\"follow-service\":\"DOWN\"").doesNotContain("OUT_OF_SERVICE");
    }

    @Test
    void oneThatHasFrozenIsDownAndDoesNotHoldTheAnswerUp() {
        var release = new CountDownLatch(1);
        SERVICES.answer(Services.POST, exchange -> {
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

            assertThat(health.body()).contains("\"post-service\":\"DOWN\"", "\"follow-service\":\"UP\"");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(8));
        } finally {
            release.countDown();
        }
    }
}
