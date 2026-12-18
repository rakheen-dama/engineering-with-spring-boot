package com.engineeringwithspringboot.showcase.paymentsystem.shop;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Http;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.ShopDatabase;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.StubCopperbell;
import java.net.ServerSocket;
import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The shop starts first. Copperbell comes up later, and still has this shop's endpoint, whose secret the shop lost. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=demo-shop", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "SHOP_DB_PASSWORD=" + ShopDatabase.PASSWORD, "GATEWAY_TO_SHOP_TOKEN=" + ShopTest.GATEWAY,
        "SHOP_SECRET_KEY=" + StubCopperbell.SECRET_KEY, "SHOP_REGISTRATION_RETRY=100ms"})
class StartupTest {

    private static final PostgreSQLContainer POSTGRES = ShopDatabase.start();
    private static final int COPPERBELL_PORT = freePort();

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("SHOP_DB_URL", () -> ShopDatabase.url(POSTGRES));
        registry.add("COPPERBELL_URL", () -> "http://127.0.0.1:" + COPPERBELL_PORT);
    }

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @Test
    void servesWithoutCopperbellAndRegistersOnceItIsThere() throws Exception {
        var http = new Http(port);
        assertThat(new Http(managementPort).send(HttpMethod.GET, "/actuator/health/readiness", null).raw()).contains("UP");
        assertThat(http.send(HttpMethod.GET, "/", null).raw()).contains("Demo Mugs", "data-testid=\"pay\"");
        var refused = http.send(HttpMethod.POST, "/orders", null);
        assertThat(refused.status()).isEqualTo(502);
        assertThat(refused.text("code")).isEqualTo("copperbell-unavailable");
        assertThat(endpointId(http)).isNull();

        var copperbell = new StubCopperbell(COPPERBELL_PORT);
        copperbell.endpoints.put("we_lost", "http://localhost:31140/webhooks");
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> endpointId(http) != null);

        Thread.sleep(500);                                        // several more runs, which must do nothing
        assertThat(copperbell.endpoints).containsOnlyKeys(endpointId(http));
        assertThat(copperbell.seen).filteredOn(s -> s.path().startsWith("/v1/webhook-endpoints"))
                .extracting(StubCopperbell.Seen::method).containsExactly("POST", "DELETE", "POST");
        assertThat(http.send(HttpMethod.POST, "/orders", null).status()).isEqualTo(201);
    }

    private static String endpointId(Http http) {
        return http.send(HttpMethod.GET, "/demo/webhook-mode", null, "X-Caller-Token", ShopTest.GATEWAY).text("endpointId");
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
