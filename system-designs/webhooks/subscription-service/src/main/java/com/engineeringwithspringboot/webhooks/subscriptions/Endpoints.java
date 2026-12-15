package com.engineeringwithspringboot.webhooks.subscriptions;

import com.engineeringwithspringboot.webhooks.subscriptions.egress.Handshake;
import com.engineeringwithspringboot.webhooks.subscriptions.egress.UrlRules;
import com.engineeringwithspringboot.webhooks.subscriptions.publish.EndpointChanges;
import java.security.SecureRandom;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Registers endpoints, verifies them, rotates their secrets. Every change is published through the outbox. */
@Service
public class Endpoints {

    /** What a merchant gets back: the endpoint, its signing secret (shown once) and how verification went. */
    public record Registration(Endpoint endpoint, String secret, String verification) {
    }

    /** A rotation: the new secret, and until when the previous one keeps signing (null: it stopped at once). */
    public record Rotation(Endpoint endpoint, String secret, Instant previousExpiresAt) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final UrlRules rules;
    private final Handshake handshake;
    private final EndpointChanges changes;
    private final SubscriptionProperties properties;
    private final Clock clock = Clock.systemUTC();

    Endpoints(JdbcClient jdbc, TransactionTemplate tx, UrlRules rules, Handshake handshake, EndpointChanges changes,
              SubscriptionProperties properties) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.rules = rules;
        this.handshake = handshake;
        this.changes = changes;
        this.properties = properties;
    }

    public Registration register(String accountId, String url, List<String> eventTypes) {
        rules.check(url);
        // The handshake is an outbound call: made before the transaction, never inside it.
        var verified = handshake.challenge(url);
        var secret = newSecret();
        var endpoint = tx.execute(status -> {
            var created = jdbc.sql("""
                    INSERT INTO endpoints (id, account_id, url, event_types, status, version)
                    VALUES (:id, :account, :url, :types, :status, 1)
                    RETURNING *""")
                    .param("id", UUID.randomUUID()).param("account", accountId).param("url", url)
                    .param("types", eventTypes.toArray(String[]::new))
                    .param("status", verified.ok() ? "ACTIVE" : "PENDING_VERIFICATION")
                    .query(Endpoints::endpoint).single();
            jdbc.sql("INSERT INTO endpoint_secrets (endpoint_id, secret) VALUES (:id, :secret)")
                    .param("id", created.id()).param("secret", secret).update();
            changes.publish(snapshot(created.id()));
            return created;
        });
        return new Registration(endpoint, secret, verified.message());
    }

    /** Runs the challenge again; a pending endpoint that echoes it becomes active. */
    public Registration verify(String accountId, UUID id) {
        var endpoint = find(accountId, id).orElseThrow(Endpoints::notFound);
        var verified = handshake.challenge(endpoint.url());
        if (verified.ok()) {
            endpoint = activate(accountId, id).orElse(endpoint);
        }
        return new Registration(endpoint, null, verified.message());
    }

    public Endpoint disable(String accountId, UUID id) {
        return change(accountId, id, "DISABLED");
    }

    /**
     * Episode 9b. A new secret signs from now on. With {@code immediate} ❌ the old one stops at once, so every
     * receiver that hasn't deployed the new secret yet rejects every delivery. With {@code overlap} both sign for
     * {@code rotation-overlap}, and the receiver can switch whenever it is ready.
     */
    public Rotation rotate(String accountId, UUID id) {
        var secret = newSecret();
        var previousExpiry = properties.overlapOnRotation() ? clock.instant().plus(properties.rotationOverlap()) : clock.instant();
        var endpoint = tx.execute(status -> {
            var updated = bump(accountId, id, null);
            jdbc.sql("UPDATE endpoint_secrets SET expires_at = :at WHERE endpoint_id = :id AND expires_at IS NULL")
                    .param("at", java.sql.Timestamp.from(previousExpiry)).param("id", id).update();
            jdbc.sql("INSERT INTO endpoint_secrets (endpoint_id, secret) VALUES (:id, :secret)")
                    .param("id", id).param("secret", secret).update();
            changes.publish(snapshot(id));
            return updated;
        });
        return new Rotation(endpoint, secret, properties.overlapOnRotation() ? previousExpiry : null);
    }

    public Optional<Endpoint> find(String accountId, UUID id) {
        return jdbc.sql("SELECT * FROM endpoints WHERE account_id = :account AND id = :id")
                .param("account", accountId).param("id", id).query(Endpoints::endpoint).optional();
    }

    public List<Endpoint> list(String accountId) {
        return jdbc.sql("SELECT * FROM endpoints WHERE account_id = :account ORDER BY created_at, id")
                .param("account", accountId).query(Endpoints::endpoint).list();
    }

    /** Active endpoints of {@code accountId} subscribed to {@code eventType}: the sync lookup of episode 3. */
    public List<EndpointSnapshot> subscribers(String accountId, String eventType) {
        return jdbc.sql("""
                SELECT id FROM endpoints
                WHERE account_id = :account AND status = 'ACTIVE' AND :type = ANY (event_types)""")
                .param("account", accountId).param("type", eventType)
                .query(UUID.class).list().stream().map(this::snapshot).toList();
    }

    public EndpointSnapshot snapshot(UUID id) {
        var endpoint = jdbc.sql("SELECT * FROM endpoints WHERE id = :id").param("id", id)
                .query(Endpoints::endpoint).optional().orElseThrow(Endpoints::notFound);
        var secrets = jdbc.sql("""
                SELECT secret, expires_at FROM endpoint_secrets WHERE endpoint_id = :id ORDER BY created_at DESC""")
                .param("id", id)
                .query((rs, n) -> new EndpointSnapshot.Secret(rs.getString(1), instant(rs, 2))).list();
        return new EndpointSnapshot(endpoint.id(), endpoint.accountId(), endpoint.url(), endpoint.eventTypes(),
                endpoint.status(), endpoint.version(), secrets);
    }

    /** Pending becomes active, unless something else (a disable) changed it during the handshake. */
    private Optional<Endpoint> activate(String accountId, UUID id) {
        return tx.execute(status -> {
            var updated = jdbc.sql("""
                    UPDATE endpoints SET version = version + 1, status = 'ACTIVE'
                    WHERE account_id = :account AND id = :id AND status = 'PENDING_VERIFICATION' RETURNING *""")
                    .param("account", accountId).param("id", id).query(Endpoints::endpoint).optional();
            updated.ifPresent(e -> changes.publish(snapshot(id)));
            return updated;
        });
    }

    private Endpoint change(String accountId, UUID id, String newStatus) {
        return tx.execute(status -> {
            var updated = bump(accountId, id, newStatus);
            changes.publish(snapshot(id));
            return updated;
        });
    }

    private Endpoint bump(String accountId, UUID id, String newStatus) {
        return jdbc.sql("""
                UPDATE endpoints SET version = version + 1, status = coalesce(:status, status)
                WHERE account_id = :account AND id = :id RETURNING *""")
                .param("status", newStatus).param("account", accountId).param("id", id)
                .query(Endpoints::endpoint).optional().orElseThrow(Endpoints::notFound);
    }

    /** Standard Webhooks' format: {@code whsec_} and 32 random bytes, base64 (the spec allows 24 to 64). */
    private static String newSecret() {
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return "whsec_" + Base64.getEncoder().encodeToString(bytes);
    }

    private static Endpoint endpoint(ResultSet rs, int row) throws SQLException {
        Array types = rs.getArray("event_types");
        return new Endpoint(rs.getObject("id", UUID.class), rs.getString("account_id"), rs.getString("url"),
                List.of((String[]) types.getArray()), rs.getString("status"), rs.getLong("version"),
                instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        var at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
