package com.engineeringwithspringboot.webhooks.delivery.pipeline;

import com.engineeringwithspringboot.webhooks.delivery.DeliveryProperties;
import com.engineeringwithspringboot.webhooks.delivery.breaker.Breaker;
import com.engineeringwithspringboot.webhooks.delivery.retry.RetryPolicy;
import com.engineeringwithspringboot.webhooks.delivery.subscriptions.Endpoint;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The {@code deliveries} table: the queue between fan-out and the workers, and the merchant's delivery log.
 * Times come from Postgres's clock ({@code now()}), the one every instance shares.
 */
@Component
public class Deliveries {

    /** A delivery with its attempts, as the merchant sees it through the gateway. */
    public record View(long id, String eventId, String eventType, UUID endpointId, String status, int attempts,
                       Instant nextAttemptAt, Instant createdAt, Instant finishedAt, List<AttemptView> log) {
    }

    public record AttemptView(int attempt, Instant startedAt, int durationMs, Integer statusCode, String error,
                              String responseBody, Instant nextAttemptAt) {
    }

    private final JdbcClient jdbc;
    private final RetryPolicy retry;
    private final Breaker breaker;
    private final DeliveryProperties properties;

    Deliveries(JdbcClient jdbc, RetryPolicy retry, Breaker breaker, DeliveryProperties properties) {
        this.jdbc = jdbc;
        this.retry = retry;
        this.breaker = breaker;
        this.properties = properties;
    }

    /**
     * Records the event and one delivery per endpoint, skipping endpoints that answered 410. Idempotent: an event
     * seen before creates nothing new ({@code UNIQUE (event_id, endpoint_id)}). Returns the deliveries created now,
     * already claimed when {@code claimNow} (the inline pipeline attempts them itself).
     */
    @Transactional
    public List<Claimed> fanOut(String eventId, String accountId, String type, String payload, List<Endpoint> endpoints,
                                String traceparent, boolean claimNow) {
        jdbc.sql("""
                INSERT INTO events (id, account_id, type, payload) VALUES (:id, :account, :type, :payload)
                ON CONFLICT (id) DO NOTHING""")
                .param("id", eventId).param("account", accountId).param("type", type).param("payload", payload)
                .update();
        var created = new ArrayList<Claimed>();
        for (var endpoint : endpoints) {
            jdbc.sql("""
                    INSERT INTO deliveries (event_id, endpoint_id, account_id, status, attempts, lease_until, traceparent)
                    SELECT :event, :endpoint, :account, :status, :attempts,
                           CASE WHEN :claim THEN now() + make_interval(secs => :lease) END, :trace
                    WHERE NOT EXISTS (SELECT 1 FROM endpoint_health WHERE endpoint_id = :endpoint AND gone)
                    ON CONFLICT (event_id, endpoint_id) DO NOTHING
                    RETURNING id, event_id, endpoint_id, account_id, attempts, traceparent""")
                    .param("event", eventId).param("endpoint", endpoint.id()).param("account", accountId)
                    .param("status", claimNow ? "IN_FLIGHT" : "PENDING").param("attempts", claimNow ? 1 : 0)
                    .param("claim", claimNow).param("lease", seconds(properties.lease())).param("trace", traceparent)
                    .query(Deliveries::claimed).optional().ifPresent(created::add);
        }
        return created;
    }

    /**
     * Claims up to {@code limit} due deliveries for the workers: pending ones whose time has come, and in-flight
     * ones whose lease ran out (their worker died). Per endpoint, no more than {@code concurrency-per-endpoint} in
     * flight; none while its circuit is open, one (the probe) once it may close; none if it is gone.
     * The final {@code UPDATE} re-checks each row, so two instances claiming at once never take the same one. The
     * cap is counted once per claim, not under a lock: two instances claiming at the same moment can each fill it
     * (and each send a probe). Exact limits across instances would need a lock per endpoint.
     */
    public List<Claimed> claim(int limit) {
        return jdbc.sql("""
                WITH busy AS (
                    SELECT endpoint_id, count(*) AS in_flight FROM deliveries
                    WHERE status = 'IN_FLIGHT' AND lease_until > now() GROUP BY endpoint_id),
                candidates AS (
                    SELECT d.id, d.next_attempt_at,
                           row_number() OVER (PARTITION BY d.endpoint_id ORDER BY d.next_attempt_at, d.id) AS rank,
                           coalesce(b.in_flight, 0) AS in_flight,
                           CASE WHEN h.open_until IS NOT NULL THEN 1 ELSE :cap END AS endpoint_cap
                    FROM deliveries d
                    LEFT JOIN busy b ON b.endpoint_id = d.endpoint_id
                    LEFT JOIN endpoint_health h ON h.endpoint_id = d.endpoint_id
                    WHERE (d.status = 'PENDING' AND d.next_attempt_at <= now()
                           OR d.status = 'IN_FLIGHT' AND d.lease_until <= now())
                      AND (h.open_until IS NULL OR h.open_until <= now())
                      AND NOT coalesce(h.gone, false)),
                picked AS (
                    SELECT id FROM candidates WHERE rank + in_flight <= endpoint_cap
                    ORDER BY next_attempt_at, id LIMIT :limit)
                UPDATE deliveries d
                SET status = 'IN_FLIGHT', attempts = d.attempts + 1, lease_until = now() + make_interval(secs => :lease)
                FROM picked
                WHERE d.id = picked.id
                  AND (d.status = 'PENDING' OR d.status = 'IN_FLIGHT' AND d.lease_until <= now())
                RETURNING d.id, d.event_id, d.endpoint_id, d.account_id, d.attempts, d.traceparent""")
                .param("cap", properties.concurrencyPerEndpoint()).param("limit", limit)
                .param("lease", seconds(properties.lease()))
                .query(Deliveries::claimed).list();
    }

    public String payload(String eventId) {
        return jdbc.sql("SELECT payload FROM events WHERE id = :id").param("id", eventId).query(String.class).single();
    }

    /**
     * Records an attempt and decides what happens next: delivered; dead (out of attempts, or 410); or pending again
     * after the retry policy's delay (or the endpoint's Retry-After, if longer, up to {@code retry-cap}). Only the holder of this attempt's
     * claim changes the delivery; a worker whose lease expired meanwhile just logs what it saw.
     */
    @Transactional
    public void record(Claimed d, Outcome outcome) {
        Instant next = null;
        if (outcome.succeeded()) {
            finish(d, "DELIVERED");
            breaker.succeeded(d.endpointId());
        } else if (outcome.gone()) {
            finish(d, "DEAD");
            jdbc.sql("""
                    INSERT INTO endpoint_health (endpoint_id, gone) VALUES (:id, true)
                    ON CONFLICT (endpoint_id) DO UPDATE SET gone = true""").param("id", d.endpointId()).update();
            jdbc.sql("UPDATE deliveries SET status = 'CANCELLED', finished_at = now() "
                            + "WHERE endpoint_id = :id AND status = 'PENDING'")
                    .param("id", d.endpointId()).update();
        } else {
            if (d.attempt() >= properties.maxAttempts()) {
                finish(d, "DEAD");
            } else {
                var delay = retry.delay(d.attempt());
                if (outcome.retryAfter() != null && outcome.retryAfter().compareTo(delay) > 0) {
                    // The endpoint may ask for longer, never for longer than the policy's longest delay.
                    delay = outcome.retryAfter().compareTo(properties.retryCap()) > 0 ? properties.retryCap()
                            : outcome.retryAfter();
                }
                next = jdbc.sql("""
                        UPDATE deliveries SET status = 'PENDING', lease_until = NULL,
                            next_attempt_at = now() + make_interval(secs => :delay)
                        WHERE id = :id AND status = 'IN_FLIGHT' AND attempts = :attempt
                        RETURNING next_attempt_at""")
                        .param("delay", seconds(delay)).param("id", d.id()).param("attempt", d.attempt())
                        .query(Timestamp.class).optional().map(Timestamp::toInstant).orElse(null);
            }
            breaker.failed(d.endpointId());
        }
        jdbc.sql("""
                INSERT INTO attempts (delivery_id, attempt, started_at, duration_ms, status_code, error, response_body,
                                      next_attempt_at)
                VALUES (:delivery, :attempt, :started, :duration, :status, :error, :body, :next)""")
                .param("delivery", d.id()).param("attempt", d.attempt())
                .param("started", Timestamp.from(outcome.startedAt())).param("duration", (int) outcome.durationMs())
                .param("status", outcome.statusCode()).param("error", outcome.error())
                .param("body", outcome.responseBody()).param("next", next == null ? null : Timestamp.from(next))
                .update();
    }

    /** The endpoint is no longer active (disabled, or unknown): nothing to deliver to. */
    public void cancel(Claimed d) {
        finish(d, "CANCELLED");
    }

    public List<View> list(String accountId, UUID endpointId) {
        var deliveries = jdbc.sql("""
                SELECT d.*, e.type FROM deliveries d JOIN events e ON e.id = d.event_id
                WHERE d.account_id = :account AND (CAST(:endpoint AS uuid) IS NULL OR d.endpoint_id = :endpoint)
                ORDER BY d.id DESC LIMIT 500""")
                .param("account", accountId).param("endpoint", endpointId)
                .query((rs, n) -> new View(rs.getLong("id"), rs.getString("event_id"), rs.getString("type"),
                        rs.getObject("endpoint_id", UUID.class), rs.getString("status"), rs.getInt("attempts"),
                        instant(rs, "next_attempt_at"), instant(rs, "created_at"), instant(rs, "finished_at"),
                        List.of()))
                .list();
        return deliveries.stream().map(this::withLog).toList();
    }

    /**
     * Sends a dead or cancelled delivery again, from attempt 1 (the dead-letter replay). Not to an endpoint that
     * answered 410: it asked to receive nothing more, and the workers would never claim the delivery.
     */
    public boolean replay(String accountId, long id) {
        return jdbc.sql("""
                UPDATE deliveries d SET status = 'PENDING', attempts = 0, next_attempt_at = now(), finished_at = NULL
                WHERE d.id = :id AND d.account_id = :account AND d.status IN ('DEAD', 'CANCELLED')
                  AND NOT EXISTS (SELECT 1 FROM endpoint_health h WHERE h.endpoint_id = d.endpoint_id AND h.gone)""")
                .param("id", id).param("account", accountId).update() == 1;
    }

    private View withLog(View v) {
        var log = jdbc.sql("""
                SELECT attempt, started_at, duration_ms, status_code, error, response_body, next_attempt_at
                FROM attempts WHERE delivery_id = :id ORDER BY id""")
                .param("id", v.id())
                .query((rs, n) -> new AttemptView(rs.getInt(1), instant(rs, "started_at"), rs.getInt(3),
                        (Integer) rs.getObject(4), rs.getString(5), rs.getString(6), instant(rs, "next_attempt_at")))
                .list();
        return new View(v.id(), v.eventId(), v.eventType(), v.endpointId(), v.status(), v.attempts(),
                v.nextAttemptAt(), v.createdAt(), v.finishedAt(), log);
    }

    private void finish(Claimed d, String status) {
        jdbc.sql("""
                UPDATE deliveries SET status = :status, lease_until = NULL, finished_at = now()
                WHERE id = :id AND status = 'IN_FLIGHT' AND attempts = :attempt""")
                .param("status", status).param("id", d.id()).param("attempt", d.attempt()).update();
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }

    private static Claimed claimed(ResultSet rs, int row) throws SQLException {
        return new Claimed(rs.getLong("id"), rs.getString("event_id"), rs.getObject("endpoint_id", UUID.class),
                rs.getString("account_id"), rs.getInt("attempts"), rs.getString("traceparent"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
