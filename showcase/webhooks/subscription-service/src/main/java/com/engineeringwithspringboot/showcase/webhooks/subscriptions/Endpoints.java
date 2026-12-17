package com.engineeringwithspringboot.showcase.webhooks.subscriptions;

import com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress.Handshake;
import com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress.UrlRules;
import com.engineeringwithspringboot.showcase.webhooks.subscriptions.publish.EndpointChanges;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Registers endpoints, verifies them, rotates their secrets. Every change is published through the outbox. */
@Service
public class Endpoints {

    private static final Logger log = LoggerFactory.getLogger(Endpoints.class);

    /** What a merchant gets back: the endpoint, its signing secret (shown once) and how verification went. */
    public record Registration(Endpoint endpoint, String secret, String verification) {
    }

    /** A rotation: the new secret, and until when the previous one keeps signing. */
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
        log.info("endpoint {} registered for {} as {} ({})", endpoint.id(), accountId, endpoint.status(),
                verified.message());
        return new Registration(endpoint, secret, verified.message());
    }

    /** Runs the challenge again; a pending endpoint that echoes it becomes active. */
    public Registration verify(String accountId, UUID id) {
        var endpoint = find(accountId, id).orElseThrow(Endpoints::notFound);
        var verified = handshake.challenge(endpoint.url());
        if (verified.ok()) {
            endpoint = activate(accountId, id).orElse(endpoint);
        }
        log.info("endpoint {} verification: {} (now {})", id, verified.message(), endpoint.status());
        return new Registration(endpoint, null, verified.message());
    }

    public Endpoint disable(String accountId, UUID id) {
        log.info("endpoint {} disabled", id);
        return change(accountId, id, "DISABLED");
    }

    /**
     * A new secret signs from now on, and the previous one keeps signing for {@code rotation-overlap}: both
     * signatures go with every webhook meanwhile, so the merchant can deploy the new secret whenever it is ready
     * (lesson episode 9b; stopping the old one at once made every delivery fail until the merchant had deployed).
     */
    public Rotation rotate(String accountId, UUID id) {
        var secret = newSecret();
        var previousExpiry = clock.instant().plus(properties.rotationOverlap());
        var endpoint = tx.execute(status -> {
            var updated = bump(accountId, id, null);
            jdbc.sql("UPDATE endpoint_secrets SET expires_at = :at WHERE endpoint_id = :id AND expires_at IS NULL")
                    .param("at", java.sql.Timestamp.from(previousExpiry)).param("id", id).update();
            jdbc.sql("INSERT INTO endpoint_secrets (endpoint_id, secret) VALUES (:id, :secret)")
                    .param("id", id).param("secret", secret).update();
            changes.publish(snapshot(id));
            return updated;
        });
        log.info("endpoint {} secret rotated; the previous secret signs until {}", id, previousExpiry);
        return new Rotation(find(accountId, id).orElse(endpoint), secret, previousExpiry);
    }

    /** With each endpoint: until when its previous secret signs, if a rotation is overlapping now. */
    private static final String SELECT = """
            SELECT e.*, (SELECT max(s.expires_at) FROM endpoint_secrets s
                         WHERE s.endpoint_id = e.id AND s.expires_at > now()) AS previous_expires_at
            FROM endpoints e""";

    public Optional<Endpoint> find(String accountId, UUID id) {
        return jdbc.sql(SELECT + " WHERE e.account_id = :account AND e.id = :id")
                .param("account", accountId).param("id", id).query(Endpoints::endpoint).optional();
    }

    public List<Endpoint> list(String accountId) {
        return jdbc.sql(SELECT + " WHERE e.account_id = :account ORDER BY e.created_at, e.id")
                .param("account", accountId).query(Endpoints::endpoint).list();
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
        var columns = rs.getMetaData();
        Instant previousExpiresAt = null;
        for (int i = 1; i <= columns.getColumnCount(); i++) {
            if (columns.getColumnLabel(i).equals("previous_expires_at")) {
                previousExpiresAt = instant(rs, "previous_expires_at");
            }
        }
        return new Endpoint(rs.getObject("id", UUID.class), rs.getString("account_id"), rs.getString("url"),
                List.of((String[]) types.getArray()), rs.getString("status"), rs.getLong("version"),
                instant(rs, "created_at"), previousExpiresAt);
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
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "no such endpoint");
    }
}
