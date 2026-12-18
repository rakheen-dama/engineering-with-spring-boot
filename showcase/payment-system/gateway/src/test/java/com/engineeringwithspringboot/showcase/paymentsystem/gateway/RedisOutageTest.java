package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

/** Redis full, frozen, then gone: nobody is let in unchecked, everyone gets a 503 that says so, in seconds. */
@DirtiesContext
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RedisOutageTest extends EdgeTest {

    private static final GenericContainer<?> OWN = redis();
    private static Browser demo;

    @DynamicPropertySource
    static void ownRedis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", OWN::getHost);
        registry.add("spring.data.redis.port", () -> OWN.getMappedPort(6379));
    }

    @Test
    @Order(1)
    void full() throws Exception {
        demo = Browser.signedIn(port, "demo");
        redisCli("CONFIG", "SET", "maxmemory", "1");
        try {
            assertNobodyGetsIn();
        } finally {
            redisCli("CONFIG", "SET", "maxmemory", "0");
        }
        assertThat(send(Signed.get("/v1/balance")).statusCode()).isEqualTo(200);
    }

    @Test
    @Order(2)
    void frozen() {
        var docker = OWN.getDockerClient();
        docker.pauseContainerCmd(OWN.getContainerId()).exec();
        try {
            assertNobodyGetsIn();
        } finally {
            docker.unpauseContainerCmd(OWN.getContainerId()).exec();
        }
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(send(Signed.get("/v1/balance")).statusCode()).isEqualTo(200);
            assertThat(demo.get("/api/payments").statusCode()).isEqualTo(200);
        });
    }

    @Test
    @Order(3)
    void gone() {
        OWN.stop();

        assertNobodyGetsIn();
    }

    private void assertNobodyGetsIn() {
        SERVICES.received.clear();
        var started = System.nanoTime();
        assertRefused(send(Signed.get("/v1/balance")), 503, "auth-unavailable");
        assertThat(SERVICES.received).as("forwarded unchecked").isEmpty();
        assertRefused(demo.get("/api/session"), 503, "auth-unavailable");
        assertRefused(demo.get("/api/payments"), 503, "auth-unavailable");
        assertRefused(new Browser(port).signIn("demo", "demo-password"), 503, "auth-unavailable");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20));

        // what needs no login doesn't need Redis, even with a session cookie
        assertThat(demo.get("/v1/elements/card.js").statusCode()).isEqualTo(200);
        assertThat(demo.get("/api/meta").statusCode()).isEqualTo(200);
        assertThat(demo.get("/").statusCode()).isEqualTo(200);
    }

    private static void redisCli(String... command) throws Exception {
        var all = new java.util.ArrayList<>(java.util.List.of("redis-cli", "-a", REDIS_PASSWORD));
        all.addAll(java.util.List.of(command));
        assertThat(OWN.execInContainer(all.toArray(String[]::new)).getStdout()).contains("OK");
    }
}
