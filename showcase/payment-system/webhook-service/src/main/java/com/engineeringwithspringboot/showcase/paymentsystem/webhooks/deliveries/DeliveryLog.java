package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.Fact;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.InvalidInput;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.support.NotFound;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The delivery log as merchants read it. Every query names the merchant. */
@Component
class DeliveryLog {

    record Delivery(String id, String eventId, String type, String paymentIntent, String endpointId, String url,
                    String status, int attempts, int maxAttempts, Instant nextAttemptAt, String lastError,
                    Instant createdAt, Instant deliveredAt, List<Fact> facts) {
    }

    record Attempt(int number, Instant at, int durationMs, Integer statusCode, String error) {
    }

    /** {@code payload}: the body as sent, byte for byte. */
    record Detail(@JsonUnwrapped Delivery delivery, String payload, List<Attempt> attemptLog) {
    }

    record Page(List<Delivery> items, String nextCursor) {
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC);
    private static final String CURSOR = "delivery:";

    private static final String SELECT = """
            SELECT d.*, e.type, e.payment_intent, e.payload, p.url
            FROM deliveries d JOIN events e ON e.id = d.event_id JOIN endpoints p ON p.id = d.endpoint_id
            WHERE d.merchant_id = :merchant
            """;

    private final JdbcClient jdbc;
    private final int maxAttempts;

    DeliveryLog(JdbcClient jdbc, WebhooksProperties properties) {
        this.jdbc = jdbc;
        this.maxAttempts = properties.maxAttempts();
    }

    /** Newest first. The next page starts below the last id of this one, so it costs the same however deep it is. */
    Page page(String merchantId, String status, String endpointId, int limit, String cursor) {
        var items = jdbc.sql(SELECT + """
                  AND d.id < :before
                  AND (CAST(:status AS text) IS NULL OR d.status = :status)
                  AND (CAST(:endpoint AS text) IS NULL OR d.endpoint_id = :endpoint)
                ORDER BY d.id DESC LIMIT :limit""")
                .param("merchant", merchantId).param("before", cursor == null ? Long.MAX_VALUE : decode(cursor))
                .param("status", status).param("endpoint", endpointId).param("limit", limit + 1)
                .query(this::delivery).list();
        if (items.size() <= limit) {
            return new Page(items, null);
        }
        var page = List.copyOf(items.subList(0, limit));
        return new Page(page, encode(page.getLast().id()));
    }

    /** Everything sent about one payment, oldest first. */
    List<Delivery> about(String merchantId, String paymentIntent) {
        return jdbc.sql(SELECT + "AND e.payment_intent = :payment ORDER BY d.id")
                .param("merchant", merchantId).param("payment", paymentIntent).query(this::delivery).list();
    }

    Detail detail(String merchantId, long id) {
        return jdbc.sql(SELECT + "AND d.id = :id").param("merchant", merchantId).param("id", id)
                .query((rs, n) -> new Detail(delivery(rs, n), rs.getString("payload"), attempts(id))).optional()
                .orElseThrow(() -> new NotFound("no such webhook delivery"));
    }

    private List<Attempt> attempts(long id) {
        return jdbc.sql("""
                SELECT number, at, duration_ms, status_code, error FROM delivery_attempts
                WHERE delivery_id = :id ORDER BY number""").param("id", id)
                .query((rs, n) -> new Attempt(rs.getInt(1), instant(rs, "at"), rs.getInt(3), rs.getObject(4, Integer.class),
                        rs.getString(5))).list();
    }

    private Delivery delivery(ResultSet rs, int row) throws SQLException {
        var status = rs.getString("status");
        var next = status.equals("pending") ? instant(rs, "next_attempt_at") : null;
        return new Delivery(String.valueOf(rs.getLong("id")), rs.getString("event_id"), rs.getString("type"),
                rs.getString("payment_intent"), rs.getString("endpoint_id"), rs.getString("url"), status,
                rs.getInt("attempts"), maxAttempts, next, rs.getString("last_error"), instant(rs, "created_at"),
                status.equals("delivered") ? instant(rs, "finished_at") : null,
                facts(status, rs.getInt("attempts"), rs.getString("last_error"), next, instant(rs, "lease_until") != null));
    }

    private List<Fact> facts(String status, int attempts, String lastError, Instant next, boolean underWay) {
        if (lastError == null || attempts == 0) {
            return List.of();
        }
        int failed = underWay ? attempts - 1 : attempts;
        var then = status.equals("failed") ? "no more tries" : underWay ? "trying again now" : "next at " + TIME.format(next);
        return List.of(new Fact("delivery-retry",
                "attempt " + failed + " of " + maxAttempts + " failed: " + lastError + "; " + then));
    }

    private static String encode(String id) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((CURSOR + id).getBytes(UTF_8));
    }

    private static long decode(String cursor) {
        try {
            var text = new String(Base64.getUrlDecoder().decode(cursor), UTF_8);
            if (text.startsWith(CURSOR)) {
                return Long.parseLong(text.substring(CURSOR.length()));
            }
        } catch (IllegalArgumentException e) {
            // not one of ours
        }
        throw new InvalidInput("cursor", "must be a nextCursor from an earlier page");
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
