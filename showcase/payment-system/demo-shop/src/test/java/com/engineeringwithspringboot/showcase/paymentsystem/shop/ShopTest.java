package com.engineeringwithspringboot.showcase.paymentsystem.shop;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell.Signing;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Http;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Http.Answer;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.ShopDatabase;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.StubCopperbell;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The shop on its own database with a stub for Copperbell, registered there before each test. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=demo-shop", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "SHOP_DB_PASSWORD=" + ShopDatabase.PASSWORD, "GATEWAY_TO_SHOP_TOKEN=" + ShopTest.GATEWAY,
        "SHOP_SECRET_KEY=" + StubCopperbell.SECRET_KEY, "SHOP_REGISTRATION_RETRY=100ms", "shop.timeout=2s"})
public abstract class ShopTest {

    public static final String GATEWAY = "test-token-gateway-to-shop";
    protected static final StubCopperbell COPPERBELL = new StubCopperbell(0);
    private static final PostgreSQLContainer POSTGRES = ShopDatabase.start();

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        registry.add("SHOP_DB_URL", () -> ShopDatabase.url(POSTGRES));
        registry.add("COPPERBELL_URL", COPPERBELL::url);
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcClient jdbc;

    @BeforeEach
    void ready() {
        COPPERBELL.charges.clear();
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> !demo("/webhook-mode").body().get("endpointId").isNull());
    }

    protected Http http() {
        return new Http(port);
    }

    protected record NewOrder(String id, String paymentIntent) {
    }

    protected NewOrder order() {
        var answer = http().send(HttpMethod.POST, "/orders", null);
        assertThat(answer.status()).isEqualTo(201);
        return new NewOrder(answer.text("id"), answer.text("paymentIntent"));
    }

    protected Answer pay(NewOrder order, String token, String key) {
        return http().send(HttpMethod.POST, "/orders/" + order.id() + "/pay",
                "{\"token\":\"" + token + "\",\"idempotencyKey\":\"" + key + "\"}");
    }

    protected static String key() {
        return UUID.randomUUID().toString();
    }

    /** As the page asks. */
    protected String status(NewOrder order) {
        return http().send(HttpMethod.GET, "/orders/" + order.id(), null).text("status");
    }

    /** Without asking Copperbell. */
    protected String stored(NewOrder order) {
        return jdbc.sql("SELECT status FROM orders WHERE id = ?").param(order.id()).query(String.class).single();
    }

    protected List<StubCopperbell.Seen> charges(NewOrder order) {
        return COPPERBELL.seen.stream()
                .filter(s -> s.path().equals("/v1/payment-intents/" + order.paymentIntent() + "/transactions")).toList();
    }

    protected Answer demo(String path) {
        return http().send(HttpMethod.GET, "/demo" + path, null, "X-Caller-Token", GATEWAY);
    }

    protected static String eventId() {
        return "evt_" + String.format("%024x", ThreadLocalRandom.current().nextLong(Long.MAX_VALUE));
    }

    protected static String event(String id, String type, String paymentIntent, Instant created, String lastError) {
        return "{\"id\":\"" + id + "\",\"type\":\"payment_intent." + type + "\",\"created\":" + created.getEpochSecond()
                + ",\"data\":{\"object\":{\"id\":\"" + paymentIntent + "\",\"object\":\"payment_intent\",\"amount\":2499,"
                + "\"currency\":\"usd\",\"status\":\"x\",\"lastError\":" + (lastError == null ? null : "\"" + lastError + "\"")
                + "}}}";
    }

    protected Answer webhook(String body) {
        return webhook(body, Instant.now(), StubCopperbell.WEBHOOK_SECRET);
    }

    protected Answer webhook(String body, Instant signedAt, String secret) {
        var t = String.valueOf(signedAt.getEpochSecond());
        return http().send(HttpMethod.POST, "/webhooks", body, "Copperbell-Signature",
                "t=" + t + ",v1=" + Signing.webhook(secret, t, body.getBytes(StandardCharsets.UTF_8)));
    }
}
