package com.engineeringwithspringboot.showcase.paymentsystem.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** The service starts against its own database, as its own user, is ready, and answers nobody it doesn't know. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=payment-service", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "PAYMENTS_DB_PASSWORD=" + SmokeTest.PASSWORD,
        "GATEWAY_TO_PAYMENTS_TOKEN=test-token-gateway_to_payments_token",
        "PAYMENTS_CREATE_TOPICS=false", "PAYMENTS_REGISTER_CONNECTOR=false",
        "PAYMENTS_SECRETS_KEY=0123456789abcdef0123456789abcdef",
        "PAYMENTS_TO_VAULT_TOKEN=test-token-payments_to_vault_token",
        "RECONCILIATION_TO_PAYMENTS_TOKEN=test-token-reconciliation_to_payments_token"})
class SmokeTest {

    static final String PASSWORD = "test-password";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withEnv("PAYMENTS_DB_PASSWORD", PASSWORD)
            .withEnv("VAULT_DB_PASSWORD", PASSWORD)
            .withEnv("RECONCILIATION_DB_PASSWORD", PASSWORD)
            .withEnv("WEBHOOKS_DB_PASSWORD", PASSWORD)
            .withEnv("CARDNETWORK_DB_PASSWORD", PASSWORD)
            .withEnv("SHOP_DB_PASSWORD", PASSWORD)
            .withEnv("PAYMENTS_CDC_PASSWORD", PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("PAYMENTS_DB_URL", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432)
                + "/payments");
    }

    @Test
    void startsReadyAndAnswersKnownCallersOnly() {
        assertThat(get(managementPort, "/actuator/health/readiness", null).getBody()).contains("\"status\":\"UP\"");
        assertThat(get(port, "/actuator/health", "test-token-gateway_to_payments_token").getStatusCode().value())
                .as("the actuator is on its own port only").isIn(403, 404);

        var stranger = get(port, "/v3/api-docs", null);
        assertThat(stranger.getStatusCode().value()).isEqualTo(401);
        assertThat(stranger.getHeaders().getContentType()).hasToString("application/problem+json;charset=UTF-8");
        assertThat(stranger.getBody()).contains("\"code\":\"caller-unknown\"");

        assertThat(get(port, "/v3/api-docs", "test-token-gateway_to_payments_token").getStatusCode().value()).isEqualTo(200);
        assertThat(get(port, "/v3/api-docs", "test-token-gateway_to_payments_token").getBody().toString())
                .as("calls between services are nobody else's business").contains("/v1/").doesNotContain("/internal/");
        assertThat(get(port, "/v3/api-docs/no-such-group", "test-token-gateway_to_payments_token").getBody()).contains("\"code\":\"not-found\"");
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
