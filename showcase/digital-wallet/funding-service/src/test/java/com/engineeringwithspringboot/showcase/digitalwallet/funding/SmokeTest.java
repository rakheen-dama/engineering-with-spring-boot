package com.engineeringwithspringboot.showcase.digitalwallet.funding;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Postgres;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/** The service starts against its own database, as its own user, is ready, and answers nobody it doesn't know. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=funding-service", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "FUNDING_DB_PASSWORD=" + Postgres.PASSWORD,
        "GATEWAY_TO_FUNDING_TOKEN=" + SmokeTest.GATEWAY,
        "FUNDING_TO_WALLET_TOKEN=test-token-funding-to-wallet",
        "FUNDING_TO_NETWORK_TOKEN=test-token-funding-to-network",
        "NETWORK_WEBHOOK_SECRET=whsec_test"})
class SmokeTest {

    static final String GATEWAY = "test-token-from-the-gateway";

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("FUNDING_DB_URL", () -> Postgres.url("funding"));
    }

    @Test
    void startsReadyAndAnswersKnownCallersOnly() {
        assertThat(get(managementPort, "/actuator/health/readiness", null).getBody()).contains("\"status\":\"UP\"");
        assertThat(get(port, "/actuator/health", GATEWAY).getStatusCode().value())
                .as("the actuator is on its own port only").isEqualTo(403);

        var stranger = get(port, "/api/top-ups", null);
        assertThat(stranger.getStatusCode().value()).isEqualTo(401);
        assertThat(stranger.getHeaders().getContentType()).hasToString("application/problem+json;charset=UTF-8");
        assertThat(stranger.getBody()).contains("\"code\":\"caller-unknown\"");
        assertThat(get(port, "/v3/api-docs", GATEWAY).getStatusCode().value()).isEqualTo(200);
        assertThat(get(port, "/api/no-such-thing", GATEWAY).getBody()).contains("\"code\":\"not-found\"");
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
