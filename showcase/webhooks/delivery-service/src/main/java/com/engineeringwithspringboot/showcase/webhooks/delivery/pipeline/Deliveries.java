package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
import com.engineeringwithspringboot.showcase.webhooks.delivery.breaker.Breaker;
import com.engineeringwithspringboot.showcase.webhooks.delivery.events.IncomingEvent;
import com.engineeringwithspringboot.showcase.webhooks.delivery.retry.JitteredBackoff;
import com.engineeringwithspringboot.showcase.webhooks.delivery.subscriptions.Endpoint;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The {@code deliveries} table: the queue between fan-out and the workers, and the merchant's delivery log.
 * Times come from Postgres's clock ({@code now()}), the one every instance shares.
 */
@Component
public class Deliveries {

    private static final Logger log = LoggerFactory.getLogger(Deliveries.class);

    /** An event as stored: its type and the exact bytes every attempt sends. */
    public record Event(String type, String payload) {
    }

    /** What a replay did. */
    public enum Replay { REPLAYED, NOT_FOUND, NOT_FINISHED, ENDPOINT_GONE }

    private final JdbcClient jdbc;
    private final JitteredBackoff retry;
    private final Breaker breaker;
    private final DeliveryProperties properties;

    Deliveries(JdbcClient jdbc, JitteredBackoff retry, Breaker breaker, DeliveryProperties properties) {
        this.jdbc = jdbc;
        this.retry = retry;
        this.breaker = breaker;
        this.properties = properties;
    }

    /**
     * Records the event and one delivery per endpoint, skipping endpoints that answered 410. Idempotent: an event
     * seen before creates nothing new ({@code UNIQUE (event_id, endpoint_id)}). Returns how many were created now.
     */
    @Transactional
    public int fanOut(IncomingEvent event, String payload, List<Endpoint> endpoints, String traceparent) {
        jdbc.sql("""
                INSERT INTO events (id, account_id, type, subject, occurred_at, payload)
                VALUES (:id, :account, :type, :subject, :occurred, :payload)
                ON CONFLICT (id) DO NOTHING""")
                .param("id", event.id()).param("account", event.accountId()).param("type", event.type())
                .param("subject", event.subject())
                .param("occurred", event.timestamp() == null ? null : Timestamp.from(event.timestamp()))
                .param("payload", payload)
                .update();
        int created = 0;
        for (var endpoint : endpoints) {
            created += jdbc.sql("""
                    INSERT INTO deliveries (event_id, endpoint_id, account_id, status, traceparent)
                    SELECT :event, :endpoint, :account, 'PENDING', :trace
                    WHERE NOT EXISTS (SELECT 1 FROM endpoint_health WHERE endpoint_id = :endpoint AND gone)
                    ON CONFLICT (event_id, endpoint_id) DO NOTHING""")
                    .param("event", event.id()).param("endpoint", endpoint.id()).param("account", event.accountId())
                    .param("trace", traceparent)
                    .update();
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
        abandonLastAttempts();
        return jdbc.sql("""
                WITH busy AS (
                    SELECT endpoint_id, count(*) AS in_flight FROM deliveries
                    WHERE status = 'IN_FLIGHT' AND lease_until > now() GROUP BY endpoint_id),
                candidates AS (
                    SELECT d.id, d.next_attempt_at, d.status AS previous_status,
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
                    SELECT id, previous_status FROM candidates WHERE rank + in_flight <= endpoint_cap
                    ORDER BY next_attempt_at, id LIMIT :limit)
                UPDATE deliveries d
                SET status = 'IN_FLIGHT', attempts = d.attempts + 1, claim = d.claim + 1,
                    lease_until = now() + make_interval(secs => :lease)
                FROM picked
                WHERE d.id = picked.id
                  AND (d.status = 'PENDING' OR d.status = 'IN_FLIGHT' AND d.lease_until <= now())
                RETURNING d.id, d.event_id, d.endpoint_id, d.account_id, d.attempts, d.claim, d.traceparent,
                          picked.previous_status""")
                .param("cap", properties.concurrencyPerEndpoint()).param("limit", limit)
                .param("lease", seconds(properties.lease()))
                .query((rs, n) -> new Claimed(rs.getLong("id"), rs.getString("event_id"),
                        rs.getObject("endpoint_id", UUID.class), rs.getString("account_id"), rs.getInt("attempts"),
                        rs.getLong("claim"), rs.getString("traceparent"),
                        "IN_FLIGHT".equals(rs.getString("previous_status"))))
                .list();
    }

    /**
     * A delivery whose last allowed attempt never recorded a result (its worker stopped, and the lease ran out) is
     * dead: claiming it again would send attempt after attempt past {@code max-attempts}, at every lease (review of
     * #63). Its attempt log gets the missing attempt, so the dead letter says why; a replay starts it again.
     */
    void abandonLastAttempts() {
        var dead = jdbc.sql("""
                WITH expired AS (
                    SELECT id, lease_until FROM deliveries
                    WHERE status = 'IN_FLIGHT' AND lease_until <= now() AND attempts >= :max
                    FOR UPDATE SKIP LOCKED),
                abandoned AS (
                    UPDATE deliveries d SET status = 'DEAD', finished_at = now(), lease_until = NULL
                    FROM expired e WHERE d.id = e.id
                    RETURNING d.id, d.attempts, e.lease_until - make_interval(secs => :lease) AS claimed_at)
                INSERT INTO attempts (delivery_id, attempt, started_at, duration_ms, error)
                SELECT id, attempts, claimed_at, 0, :error FROM abandoned
                RETURNING delivery_id""")
                .param("max", properties.maxAttempts()).param("lease", seconds(properties.lease()))
                .param("error", ABANDONED).query(Long.class).list();
        dead.forEach(id -> log.warn("delivery {} dead: its last attempt ({} of {}) recorded no result before its "
                + "lease ran out; it can be replayed", id, properties.maxAttempts(), properties.maxAttempts()));
    }

    static final String ABANDONED = "no result recorded: the worker stopped and its lease ran out";

    public Event event(String eventId) {
        return jdbc.sql("SELECT type, payload FROM events WHERE id = :id").param("id", eventId).query(Event.class)
                .single();
    }

    /**
     * Records an attempt and decides what happens next: delivered; dead (out of attempts, or 410); or pending again
     * after the backoff's delay (or the endpoint's Retry-After, if longer, up to {@code retry-cap}).
     * <p>
     * Only the holder of the current claim changes anything: the delivery, and through it the endpoint's health
     * (breaker, gone). A worker whose lease expired meanwhile, and whose delivery another worker has claimed since,
     * only adds what it saw to the attempt log: its 410 or its failure is old news (lesson episode 7).
     */
    @Transactional
    public void record(Claimed d, Outcome outcome) {
        Instant next = null;
        if (outcome.succeeded()) {
            if (finish(d, "DELIVERED")) {
                breaker.succeeded(d.endpointId());
                log.debug("delivery {} delivered on attempt {} (HTTP {}, {} ms)", d.id(), d.attempt(),
                        outcome.statusCode(), outcome.durationMs());
            }
        } else if (outcome.gone()) {
            if (finish(d, "DEAD")) {
                log.warn("delivery {}: endpoint {} answered 410 Gone; the endpoint gets nothing more and its "
                        + "pending deliveries are cancelled", d.id(), d.endpointId());
                jdbc.sql("""
                        INSERT INTO endpoint_health (endpoint_id, gone) VALUES (:id, true)
                        ON CONFLICT (endpoint_id) DO UPDATE SET gone = true""").param("id", d.endpointId()).update();
                jdbc.sql("UPDATE deliveries SET status = 'CANCELLED', finished_at = now() "
                                + "WHERE endpoint_id = :id AND status = 'PENDING'")
                        .param("id", d.endpointId()).update();
            }
        } else {
            boolean owned;
            if (d.attempt() >= properties.maxAttempts()) {
                owned = finish(d, "DEAD");
                if (owned) {
                    log.warn("delivery {} dead after {} attempts (last: {}); it can be replayed", d.id(), d.attempt(),
                            describe(outcome));
                }
            } else {
                var delay = retry.delay(d.attempt());
                if (outcome.retryAfter() != null && outcome.retryAfter().compareTo(delay) > 0) {
                    // The endpoint may ask for longer, never for longer than the longest delay.
                    delay = outcome.retryAfter().compareTo(properties.retryCap()) > 0 ? properties.retryCap()
                            : outcome.retryAfter();
                }
                next = jdbc.sql("""
                        UPDATE deliveries SET status = 'PENDING', lease_until = NULL,
                            next_attempt_at = now() + make_interval(secs => :delay)
                        WHERE id = :id AND status = 'IN_FLIGHT' AND claim = :claim
                        RETURNING next_attempt_at""")
                        .param("delay", seconds(delay)).param("id", d.id()).param("claim", d.claim())
                        .query(Timestamp.class).optional().map(Timestamp::toInstant).orElse(null);
                owned = next != null;
                if (owned) {
                    log.info("delivery {} attempt {} of {} failed ({}); next attempt at {}", d.id(), d.attempt(),
                            properties.maxAttempts(), describe(outcome), next);
                }
            }
            if (owned) {
                breaker.failed(d.endpointId());
            } else {
                log.info("delivery {} attempt {} failed ({}) after its lease was taken over; logged only",
                        d.id(), d.attempt(), describe(outcome));
            }
        }
        log(d, outcome, next);
    }

    /** The endpoint is no longer active (disabled, or unknown): nothing to deliver to. Logged as a non-attempt. */
    @Transactional
    public void cancel(Claimed d) {
        if (finish(d, "CANCELLED")) {
            log(d, new Outcome(Instant.now(), 0, null, "not sent: the endpoint is no longer active", null, null), null);
        }
    }

    /**
     * Sends a dead or cancelled delivery again, from attempt 1 (the dead-letter replay): the retry budget starts
     * again, the claim counter doesn't, so no worker from before the replay can mistake the delivery for its own.
     * Not to an endpoint that answered 410: it asked to receive nothing more, and the workers would never claim it.
     */
    @Transactional
    public Replay replay(String accountId, long id) {
        var row = jdbc.sql("""
                SELECT d.status, coalesce(h.gone, false) AS gone FROM deliveries d
                LEFT JOIN endpoint_health h ON h.endpoint_id = d.endpoint_id
                WHERE d.id = :id AND d.account_id = :account FOR UPDATE OF d""")
                .param("id", id).param("account", accountId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getBoolean(2)}).optional();
        if (row.isEmpty()) {
            return Replay.NOT_FOUND;
        }
        var status = (String) row.get()[0];
        if (!status.equals("DEAD") && !status.equals("CANCELLED")) {
            return Replay.NOT_FINISHED;
        }
        if ((Boolean) row.get()[1]) {
            return Replay.ENDPOINT_GONE;
        }
        jdbc.sql("""
                UPDATE deliveries SET status = 'PENDING', attempts = 0, next_attempt_at = now(), finished_at = NULL
                WHERE id = :id""").param("id", id).update();
        log.info("delivery {} replayed from {}: its retry budget starts again", id, status);
        return Replay.REPLAYED;
    }

    /**
     * One page of the delivery log, newest first, by keyset ({@code id < before}): it reads only the page, however
     * long the log is.
     */
    public DeliveryViews.Page page(String accountId, DeliveryViews.Filter filter, Long before, int limit) {
        var items = jdbc.sql("""
                SELECT d.*, e.type, e.subject,
                       (SELECT CASE WHEN a.status_code IS NOT NULL THEN 'HTTP ' || a.status_code ELSE a.error END
                        FROM attempts a WHERE a.delivery_id = d.id ORDER BY a.id DESC LIMIT 1) AS last_outcome
                FROM deliveries d JOIN events e ON e.id = d.event_id
                WHERE d.account_id = :account
                  AND (CAST(:before AS bigint) IS NULL OR d.id < :before)
                  AND (CAST(:endpoint AS uuid) IS NULL OR d.endpoint_id = :endpoint)
                  AND (CAST(:statuses AS text[]) IS NULL OR d.status = ANY (CAST(:statuses AS text[])))
                  AND (CAST(:subject AS text) IS NULL OR e.subject = :subject)
                  AND (CAST(:type AS text) IS NULL OR e.type = :type)
                ORDER BY d.id DESC LIMIT :limit""")
                .param("account", accountId).param("before", before).param("endpoint", filter.endpointId())
                .param("statuses", filter.statuses() == null ? null : filter.statuses().toArray(String[]::new))
                .param("subject", filter.subject()).param("type", filter.eventType())
                .param("limit", limit + 1)
                .query(this::summary).list();
        var more = items.size() > limit;
        var page = more ? items.subList(0, limit) : items;
        return new DeliveryViews.Page(List.copyOf(page), more ? page.getLast().id() : null,
                properties.maxAttempts());
    }

    /** One delivery with its event, its attempts and its timeline. */
    public Optional<DeliveryViews.Detail> detail(String accountId, long id) {
        return jdbc.sql("""
                SELECT d.*, e.type, e.subject, e.payload, e.occurred_at, e.received_at,
                       (SELECT count(*) FROM deliveries f WHERE f.event_id = d.event_id) AS fan_out,
                       (SELECT CASE WHEN a.status_code IS NOT NULL THEN 'HTTP ' || a.status_code ELSE a.error END
                        FROM attempts a WHERE a.delivery_id = d.id ORDER BY a.id DESC LIMIT 1) AS last_outcome,
                       now() AS db_now
                FROM deliveries d JOIN events e ON e.id = d.event_id
                WHERE d.id = :id AND d.account_id = :account""")
                .param("id", id).param("account", accountId)
                .query((rs, n) -> {
                    var summary = summary(rs, n);
                    var leaseUntil = instant(rs, "lease_until");
                    var now = instant(rs, "db_now");
                    var log = attempts(id);
                    var ceiling = summary.status().equals("PENDING") && summary.attempts() > 0
                            ? retry.ceiling(summary.attempts()).toMillis() : null;
                    return new DeliveryViews.Detail(summary, rs.getString("payload"), instant(rs, "occurred_at"),
                            instant(rs, "received_at"), rs.getInt("fan_out"), rs.getLong("claim"), leaseUntil,
                            properties.maxAttempts(), ceiling, log,
                            Timeline.of(log, summary.attempts(), summary.status(), leaseUntil, now));
                })
                .optional();
    }

    private List<DeliveryViews.Attempt> attempts(long deliveryId) {
        return jdbc.sql("""
                SELECT attempt, started_at, duration_ms, status_code, error, response_body, next_attempt_at
                FROM attempts WHERE delivery_id = :id ORDER BY id""")
                .param("id", deliveryId)
                .query((rs, n) -> new DeliveryViews.Attempt(rs.getInt(1), instant(rs, "started_at"), rs.getInt(3),
                        (Integer) rs.getObject(4), rs.getString(5), rs.getString(6), instant(rs, "next_attempt_at")))
                .list();
    }

    private static String describe(Outcome outcome) {
        return outcome.statusCode() != null ? "HTTP " + outcome.statusCode() : outcome.error();
    }

    private void log(Claimed d, Outcome outcome, Instant next) {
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

    /** Ends the delivery, if this claim is still the current one; whether it was. */
    private boolean finish(Claimed d, String status) {
        return jdbc.sql("""
                UPDATE deliveries SET status = :status, lease_until = NULL, finished_at = now()
                WHERE id = :id AND status = 'IN_FLIGHT' AND claim = :claim""")
                .param("status", status).param("id", d.id()).param("claim", d.claim()).update() == 1;
    }

    private DeliveryViews.Summary summary(ResultSet rs, int row) throws SQLException {
        return new DeliveryViews.Summary(rs.getLong("id"), rs.getString("event_id"), rs.getString("type"),
                rs.getString("subject"), rs.getObject("endpoint_id", UUID.class), rs.getString("status"),
                rs.getInt("attempts"), instant(rs, "next_attempt_at"), instant(rs, "created_at"),
                instant(rs, "finished_at"), rs.getString("last_outcome"));
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        var at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
