package com.engineeringwithspringboot.showcase.paymentsystem.shop.webhooks;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.ShopProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell.Signing;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.orders.Orders;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the shop does with a webhook: check the signature over the bytes as they came, drop an event it has accepted
 * before, and only then believe it. The event's id, its effect on the order and the note of the call are one transaction.
 */
@Service
public class Webhooks {

    public enum Mode { NORMAL, UNAVAILABLE }

    private record Event(String id, String type, long created, String paymentIntent, String lastError) {
    }

    private static final Pattern SIGNATURE = Pattern.compile("t=([0-9]{1,11}),v1=([0-9a-f]{64})");

    private final JdbcClient jdbc;
    private final Endpoint endpoint;
    private final Orders orders;
    private final JsonMapper json;
    private final Duration tolerance;
    /** In memory: a restarted shop answers normally. */
    private final AtomicReference<Mode> mode = new AtomicReference<>(Mode.NORMAL);

    Webhooks(JdbcClient jdbc, Endpoint endpoint, Orders orders, JsonMapper json, ShopProperties properties) {
        this.jdbc = jdbc;
        this.endpoint = endpoint;
        this.orders = orders;
        this.json = json;
        this.tolerance = properties.signatureTolerance();
    }

    public Mode mode() {
        return mode.get();
    }

    public void mode(Mode next) {
        mode.set(next);
    }

    /** Returns the HTTP status to answer with: 200, 400 (not signed by Copperbell, or too long ago) or 503. */
    @Transactional
    public int receive(String signature, byte[] body) {
        var event = read(body);
        boolean verified = verified(signature, body);
        if (mode.get() == Mode.UNAVAILABLE) {
            return note(event, verified, false, 503);
        }
        if (!verified) {
            return note(event, false, false, 400);
        }
        boolean repeat = jdbc.sql("INSERT INTO accepted_events (id) VALUES (?) ON CONFLICT DO NOTHING").param(event.id())
                .update() == 0;                                 // of two at once, the second waits here for the first
        if (!repeat) {
            apply(event);
        }
        return note(event, true, repeat, 200);
    }

    /** {@code t=<Unix seconds>,v1=<hex>}, signed with our endpoint's secret, at most the tolerance ago. */
    private boolean verified(String signature, byte[] body) {
        var parts = signature == null ? null : SIGNATURE.matcher(signature);
        var secret = endpoint.secret();
        if (parts == null || !parts.matches() || secret.isEmpty()) {
            return false;
        }
        var signedAt = Instant.ofEpochSecond(Long.parseLong(parts.group(1)));
        var expected = Signing.webhook(secret.get(), parts.group(1), body);
        return Duration.between(signedAt, Instant.now()).abs().compareTo(tolerance) <= 0
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), parts.group(2).getBytes(StandardCharsets.UTF_8));
    }

    private int note(Event event, boolean verified, boolean repeat, int answer) {
        jdbc.sql("""
                INSERT INTO webhook_calls (event_id, type, payment_intent, verified, repeat, answered)
                VALUES (?, ?, ?, ?, ?, ?)""")
                .params(event.id(), event.type(), event.paymentIntent(), verified, repeat, answer).update();
        return answer;
    }

    /** {@code processing} says nothing the shop doesn't know: it started the charge, and this may come after its end. */
    private void apply(Event event) {
        switch (event.type()) {
            case "payment_intent.succeeded" -> orders.paid(event.paymentIntent());
            case "payment_intent.payment_failed" ->
                    orders.declinedAt(event.paymentIntent(), Instant.ofEpochSecond(event.created()), event.lastError());
            default -> { }
        }
    }

    /** Whatever can be read of it; what can't is empty, and won't have a valid signature either. */
    private Event read(byte[] body) {
        JsonNode event;
        try {
            event = json.readTree(body);
        } catch (JacksonException e) {
            event = json.missingNode();
        }
        var payment = event.path("data").path("object");
        return new Event(text(event, "id"), text(event, "type"), event.path("created").asLong(0), text(payment, "id"),
                payment.path("lastError").asStringOpt().orElse(null));
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asStringOpt().orElse("").replace('\0', ' ');
    }
}
