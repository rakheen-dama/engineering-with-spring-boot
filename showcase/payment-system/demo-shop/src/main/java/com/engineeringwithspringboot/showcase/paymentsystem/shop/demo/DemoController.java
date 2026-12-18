package com.engineeringwithspringboot.showcase.paymentsystem.shop.demo;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.webhooks.Endpoint;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.webhooks.Webhooks;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.webhooks.Webhooks.Mode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The stand-in's controls (contracts/openapi/demo-api.yaml): what the shop sent and received, and its webhook mode. */
@RestController
@RequestMapping("/demo")
class DemoController {

    record Items<T>(List<T> items) {
    }

    record NewMode(@NotNull @Pattern(regexp = "normal|unavailable", message = "must be normal or unavailable") String mode) {
    }

    record WebhookMode(String mode, String endpointId) {
    }

    record WebhookCall(Instant at, String eventId, String type, String paymentIntent, boolean verified, boolean repeat,
                       int answered) {
    }

    record SentCharge(Instant at, String method, String path, String idempotencyKey, String body, Integer answer) {
    }

    private final JdbcClient jdbc;
    private final RequestLog requests;
    private final Webhooks webhooks;
    private final Endpoint endpoint;

    DemoController(JdbcClient jdbc, RequestLog requests, Webhooks webhooks, Endpoint endpoint) {
        this.jdbc = jdbc;
        this.requests = requests;
        this.webhooks = webhooks;
        this.endpoint = endpoint;
    }

    @GetMapping("/webhook-mode")
    WebhookMode webhookMode() {
        return new WebhookMode(webhooks.mode().name().toLowerCase(), endpoint.id().orElse(null));
    }

    @PutMapping("/webhook-mode")
    WebhookMode webhookMode(@Valid @RequestBody NewMode mode) {
        webhooks.mode(Mode.valueOf(mode.mode().toUpperCase()));
        return webhookMode();
    }

    @GetMapping("/requests")
    Items<RequestLog.Received> requests(@RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit,
                                        @RequestParam(defaultValue = "1970-01-01T00:00:00Z") Instant since) {
        return new Items<>(requests.latest(limit, since));
    }

    @GetMapping("/webhooks")
    Items<WebhookCall> webhooks(@RequestParam(required = false) String paymentIntent) {
        return new Items<>(jdbc.sql("""
                SELECT at, event_id, type, payment_intent, verified, repeat, answered FROM (
                    SELECT * FROM webhook_calls WHERE ?::text IS NULL OR payment_intent = ? ORDER BY id DESC LIMIT 50) newest
                ORDER BY id""")
                .params(paymentIntent, paymentIntent).query(WebhookCall.class).list());
    }

    @GetMapping("/charges")
    Items<SentCharge> charges(@RequestParam String paymentIntent) {
        return new Items<>(jdbc.sql("""
                SELECT at, method, path, idempotency_key, body, answer FROM charges WHERE payment_intent = ? ORDER BY id""")
                .param(paymentIntent).query(SentCharge.class).list());
    }
}
