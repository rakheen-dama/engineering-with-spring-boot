package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.endpoints.SecretBox;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The queue side of the {@code deliveries} table, shared by every instance. A delivery is claimed for the length of a
 * lease, sent with no connection held, and its outcome recorded. Times are Postgres's, the one clock all share.
 */
@Component
class Deliveries {

    static final String NO_RESULT = "no result recorded: the sender stopped during this attempt";

    private static final Logger log = LoggerFactory.getLogger(Deliveries.class);

    private final JdbcClient jdbc;
    private final Backoff backoff;
    private final WebhooksProperties properties;

    Deliveries(JdbcClient jdbc, Backoff backoff, WebhooksProperties properties) {
        this.jdbc = jdbc;
        this.backoff = backoff;
        this.properties = properties;
    }

    /**
     * Claims up to {@code limit} due deliveries, the longest due first and no more than {@code max-per-endpoint} under
     * way to one endpoint, so a shop that is slow to answer can't take every worker. Rows another instance is claiming
     * are skipped, and the conditions are checked again under the row's lock, so a delivery has one holder at a time.
     * (The limit per endpoint is counted, not locked: two instances claiming at the same moment can each fill it.)
     */
    List<Claimed> claim(int limit) {
        return jdbc.sql("""
                WITH busy AS (
                    SELECT endpoint_id, count(*) AS under_way FROM deliveries
                    WHERE status = 'pending' AND lease_until IS NOT NULL GROUP BY endpoint_id),
                due AS (
                    SELECT d.id, d.next_attempt_at, coalesce(b.under_way, 0)
                        + row_number() OVER (PARTITION BY d.endpoint_id ORDER BY d.next_attempt_at, d.id) AS place
                    FROM deliveries d LEFT JOIN busy b ON b.endpoint_id = d.endpoint_id
                    WHERE d.status = 'pending' AND d.lease_until IS NULL AND d.next_attempt_at <= now()),
                picked AS (
                    SELECT id FROM due WHERE place <= :perEndpoint ORDER BY next_attempt_at, id LIMIT :limit),
                locked AS (
                    SELECT d.id FROM deliveries d JOIN picked ON picked.id = d.id
                    WHERE d.status = 'pending' AND d.lease_until IS NULL AND d.next_attempt_at <= now()
                    FOR UPDATE OF d SKIP LOCKED)
                UPDATE deliveries d
                SET attempts = d.attempts + 1, lease_until = now() + make_interval(secs => :lease)
                FROM locked, events e, endpoints p
                WHERE d.id = locked.id AND e.id = d.event_id AND p.id = d.endpoint_id
                RETURNING d.id, d.attempts, e.id AS event_id, e.type, e.payload, e.traceparent,
                          p.id AS endpoint_id, p.url, p.secret_ciphertext, p.secret_nonce""")
                .param("perEndpoint", properties.maxPerEndpoint()).param("limit", limit)
                .param("lease", seconds(properties.lease()))
                .query((rs, n) -> new Claimed(rs.getLong("id"), rs.getInt("attempts"), rs.getString("event_id"),
                        rs.getString("type"), rs.getString("payload"), rs.getString("traceparent"),
                        rs.getString("endpoint_id"), rs.getString("url"),
                        new SecretBox.Sealed(rs.getBytes("secret_ciphertext"), rs.getBytes("secret_nonce"))))
                .list();
    }

    /**
     * Frees deliveries whose lease ran out: whoever held them stopped before recording a result. They are due again at
     * once, unless that was the last attempt allowed. The shop may have had the event already; its id tells it so.
     */
    @Transactional
    public void releaseExpired() {
        var released = jdbc.sql("""
                WITH expired AS (
                    SELECT id, attempts, lease_until FROM deliveries
                    WHERE status = 'pending' AND lease_until <= now() FOR UPDATE SKIP LOCKED),
                logged AS (
                    INSERT INTO delivery_attempts (delivery_id, number, at, duration_ms, error)
                    SELECT id, attempts, lease_until - make_interval(secs => :lease), 0, :error FROM expired
                    ON CONFLICT (delivery_id, number) DO NOTHING)
                UPDATE deliveries d
                SET lease_until = NULL, next_attempt_at = now(), last_error = :error,
                    status = CASE WHEN d.attempts >= :max THEN 'failed' ELSE 'pending' END,
                    finished_at = CASE WHEN d.attempts >= :max THEN now() END
                FROM expired WHERE d.id = expired.id
                RETURNING d.id, d.event_id, d.endpoint_id, d.attempts, d.status""")
                .param("lease", seconds(properties.lease())).param("error", NO_RESULT)
                .param("max", properties.maxAttempts())
                .query((rs, n) -> "delivery %d of event %s to %s: attempt %d recorded no result before its lease ran out; now %s"
                        .formatted(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getString(5)))
                .list();
        released.forEach(log::warn);
    }

    /**
     * Records an attempt and what follows from it: delivered, due again later, or failed for good. Only the newest
     * claim changes the delivery. A sender that lost its lease meanwhile only completes its own line in the log.
     */
    @Transactional
    public void record(Claimed claimed, Outcome outcome) {
        String next;
        if (outcome.delivered()) {
            finish(claimed, "delivered", null);
            next = "delivered";
        } else if (claimed.attempt() >= properties.maxAttempts()) {
            finish(claimed, "failed", outcome.failure());
            next = "that was the last try";
        } else {
            var delay = backoff.after(claimed.attempt());
            jdbc.sql("""
                    UPDATE deliveries SET lease_until = NULL, last_error = :error,
                        next_attempt_at = now() + make_interval(secs => :delay)
                    WHERE id = :id AND status = 'pending' AND attempts = :attempt""")
                    .param("error", outcome.failure()).param("delay", seconds(delay))
                    .param("id", claimed.id()).param("attempt", claimed.attempt()).update();
            next = "next in " + delay.toMillis() + " ms";
        }
        jdbc.sql("""
                INSERT INTO delivery_attempts (delivery_id, number, at, duration_ms, status_code, error)
                VALUES (:id, :number, :at, :duration, :status, :error)
                ON CONFLICT (delivery_id, number) DO UPDATE SET at = excluded.at, duration_ms = excluded.duration_ms,
                    status_code = excluded.status_code, error = excluded.error""")
                .param("id", claimed.id()).param("number", claimed.attempt()).param("at", Timestamp.from(outcome.at()))
                .param("duration", (int) outcome.durationMs()).param("status", outcome.statusCode())
                .param("error", outcome.error()).update();
        log.info("delivery {} of {} {} to {}: attempt {} of {}: {}; {}", claimed.id(), claimed.type(), claimed.eventId(),
                claimed.endpointId(), claimed.attempt(), properties.maxAttempts(),
                outcome.delivered() ? outcome.statusCode() : outcome.failure(), next);
    }

    private void finish(Claimed claimed, String status, String error) {
        jdbc.sql("""
                UPDATE deliveries SET status = :status, last_error = :error, finished_at = now(), lease_until = NULL
                WHERE id = :id AND status = 'pending' AND attempts = :attempt""")
                .param("status", status).param("error", error)
                .param("id", claimed.id()).param("attempt", claimed.attempt()).update();
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }
}
