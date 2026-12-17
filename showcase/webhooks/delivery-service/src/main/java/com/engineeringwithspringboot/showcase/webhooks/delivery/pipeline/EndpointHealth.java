package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What delivery-service knows about each endpoint of an account: its copy of the endpoint (and how recent it is),
 * the circuit breaker, and whether it answered 410. Read-only.
 */
@Component
public class EndpointHealth {

    /** HEALTHY, FAILING (failures below the threshold), OPEN (circuit open), PROBING (cooldown over, one probe
     *  allowed), GONE (answered 410). */
    public enum State { HEALTHY, FAILING, OPEN, PROBING, GONE }

    /**
     * @param replicaVersion   the version of the endpoint in this service's copy (compare with subscription-service's)
     * @param replicaUpdatedAt when the copy last changed
     */
    public record View(UUID endpointId, String url, String replicaStatus, long replicaVersion, Instant replicaUpdatedAt,
                       State state, int consecutiveFailures, Instant openUntil, boolean gone, int pending,
                       int inFlight) {
    }

    private final JdbcClient jdbc;

    EndpointHealth(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<View> list(String accountId) {
        return jdbc.sql("""
                SELECT r.id, r.url, r.status, r.version, r.updated_at,
                       coalesce(h.consecutive_failures, 0) AS failures, h.open_until, coalesce(h.gone, false) AS gone,
                       h.open_until > now() AS open_now,
                       (SELECT count(*) FROM deliveries d WHERE d.endpoint_id = r.id AND d.status = 'PENDING') AS pending,
                       (SELECT count(*) FROM deliveries d WHERE d.endpoint_id = r.id AND d.status = 'IN_FLIGHT')
                           AS in_flight
                FROM endpoint_replica r LEFT JOIN endpoint_health h ON h.endpoint_id = r.id
                WHERE r.account_id = :account ORDER BY r.id""")
                .param("account", accountId).query(EndpointHealth::view).list();
    }

    private static View view(ResultSet rs, int row) throws SQLException {
        var openUntil = Deliveries.instant(rs, "open_until");
        boolean gone = rs.getBoolean("gone");
        int failures = rs.getInt("failures");
        State state;
        if (gone) {
            state = State.GONE;
        } else if (openUntil != null && rs.getBoolean("open_now")) {
            state = State.OPEN;
        } else if (openUntil != null) {
            state = State.PROBING;
        } else if (failures > 0) {
            state = State.FAILING;
        } else {
            state = State.HEALTHY;
        }
        return new View(rs.getObject("id", UUID.class), rs.getString("url"), rs.getString("status"),
                rs.getLong("version"), Deliveries.instant(rs, "updated_at"), state, failures, openUntil, gone,
                rs.getInt("pending"), rs.getInt("in_flight"));
    }
}
