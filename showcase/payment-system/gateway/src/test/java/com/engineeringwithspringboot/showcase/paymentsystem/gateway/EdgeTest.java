package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

/** The gateway on a real port, with a real Redis and every service behind it a recording stand-in ({@link Services}). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=gateway", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "REDIS_PASSWORD=" + EdgeTest.REDIS_PASSWORD, "SESSION_COOKIE_SECURE=false",
        "GATEWAY_TO_PAYMENTS_TOKEN=token-payments", "GATEWAY_TO_VAULT_TOKEN=token-vault",
        "GATEWAY_TO_RECONCILIATION_TOKEN=token-reconciliation", "GATEWAY_TO_WEBHOOKS_TOKEN=token-webhooks",
        "GATEWAY_TO_NETWORK_TOKEN=token-network", "GATEWAY_TO_SHOP_TOKEN=token-shop",
        "DASHBOARD_DEMO_PASSWORD=demo-password", "DASHBOARD_OTHER_PASSWORD=other-password",
        "DASHBOARD_OPERATOR_PASSWORD=operator-password"})
abstract class EdgeTest {

    static final String REDIS_PASSWORD = "test-password";

    /** One for all test classes; Testcontainers' reaper stops it. */
    static final GenericContainer<?> REDIS = redis();
    static final Services SERVICES = new Services();

    @LocalServerPort
    int port;

    @Autowired
    StringRedisTemplate redis;

    static GenericContainer<?> redis() {
        var redis = new GenericContainer<>("redis:8.12.1-alpine")
                .withCommand("redis-server", "--requirepass", REDIS_PASSWORD, "--maxmemory-policy", "noeviction")
                .withExposedPorts(6379);
        redis.start();
        return redis;
    }

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("REDIS_HOST", REDIS::getHost);
        registry.add("REDIS_PORT", () -> REDIS.getMappedPort(6379));
        serviceAddresses(registry);
    }

    static void serviceAddresses(DynamicPropertyRegistry registry) {
        registry.add("PAYMENTS_URL", () -> SERVICES.url("payment-service"));
        registry.add("VAULT_URL", () -> SERVICES.url("card-vault"));
        registry.add("RECONCILIATION_URL", () -> SERVICES.url("reconciliation-service"));
        registry.add("WEBHOOKS_URL", () -> SERVICES.url("webhook-service"));
        registry.add("DEMO_NETWORK_URL", () -> SERVICES.url("card-network"));
        registry.add("DEMO_SHOP_URL", () -> SERVICES.url("demo-shop"));
    }

    @BeforeEach
    void reset() {
        SERVICES.reset();
    }

    HttpResponse<String> send(Signed request) {
        return Browser.exchange(request.to(port));
    }

    static HttpResponse<String> send(HttpRequest.Builder request) {
        return Browser.exchange(request);
    }

    static void assertRefused(HttpResponse<String> response, int status, String code) {
        assertThat(response.body()).contains("\"code\":\"" + code + "\"").contains("\"status\":" + status);
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.headers().firstValue("X-Trace-Id")).isPresent();
    }
}
