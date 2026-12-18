package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The edge on its own: ready with Redis, the UI from its jar, nothing open that isn't listed, and a service that can't be
 * reached (port 9 on loopback: nothing listens) named in the answer.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=gateway", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "REDIS_PASSWORD=" + SmokeTest.PASSWORD, "PAYMENTS_URL=http://127.0.0.1:9",
        "GATEWAY_TO_PAYMENTS_TOKEN=test-token-payments", "GATEWAY_TO_VAULT_TOKEN=test-token-vault",
        "GATEWAY_TO_RECONCILIATION_TOKEN=test-token-reconciliation", "GATEWAY_TO_WEBHOOKS_TOKEN=test-token-webhooks",
        "DASHBOARD_DEMO_PASSWORD=demo-password", "DASHBOARD_OTHER_PASSWORD=other-password",
        "DASHBOARD_OPERATOR_PASSWORD=operator-password"})
class SmokeTest {

    static final String PASSWORD = "test-password";

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.12.1-alpine")
            .withCommand("redis-server", "--requirepass", PASSWORD).withExposedPorts(6379);

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("REDIS_HOST", REDIS::getHost);
        registry.add("REDIS_PORT", () -> REDIS.getMappedPort(6379));
    }

    @Test
    void startsReadyAndOpensNothingThatIsNotListed() {
        assertThat(get(managementPort, "/actuator/health/readiness").getBody()).contains("\"status\":\"UP\"");
        assertThat(get(port, "/actuator/health").getStatusCode().value())
                .as("the actuator is on its own port only").isEqualTo(404);
        assertThat(get(port, "/").getBody()).contains("<div id=\"root\">");

        var meta = get(port, "/api/meta");
        assertThat(meta.getBody()).contains("\"app\":\"payment-system\"").contains("\"demo\":false");
        assertThat(meta.getHeaders().getFirst("X-Trace-Id")).matches("[0-9a-f]{32}");

        for (var path : new String[] {"/api/payments", "/api/operator/ledger", "/v1/payment-intents"}) {
            var refused = get(port, path);
            assertThat(refused.getStatusCode().value()).as(path).isEqualTo(401);
            assertThat(refused.getBody()).as(path).contains(
                    path.startsWith("/v1") ? "\"code\":\"signature-missing\"" : "\"code\":\"not-signed-in\"");
        }

        var unreachable = get(port, "/api/docs/payment-service");
        assertThat(unreachable.getStatusCode().value()).isEqualTo(502);
        assertThat(unreachable.getBody()).contains("\"code\":\"upstream-unavailable\"")
                .contains("\"service\":\"payment-service\"");
        assertThat(get(port, "/api/docs/card-network").getStatusCode().value())
                .as("no stand-ins configured, no routes to them").isEqualTo(404);
    }

    private static ResponseEntity<String> get(int port, String path) {
        return RestClient.create("http://127.0.0.1:" + port).get().uri(path)
                .retrieve().onStatus(s -> true, (request, response) -> { }).toEntity(String.class);
    }
}
