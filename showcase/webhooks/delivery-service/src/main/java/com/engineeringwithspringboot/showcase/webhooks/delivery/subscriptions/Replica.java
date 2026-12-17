package com.engineeringwithspringboot.showcase.webhooks.delivery.subscriptions;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code endpoint_replica} table: this service's own copy of subscription-service's endpoints, kept by
 * {@link ReplicaListener} (lesson episode 3). Deliveries go on while subscription-service is down; the price is
 * staleness: a change reaches the copy after the outbox relay and the listener have passed it on (well under a
 * second here), and an endpoint registered a moment before an event may miss that event.
 */
@Component
public class Replica {

    private static final TypeReference<List<Endpoint.Secret>> SECRETS = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Replica(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Applies a snapshot unless the copy already holds a newer one (a replayed topic may bring old ones). */
    public void apply(Endpoint e) {
        jdbc.sql("""
                INSERT INTO endpoint_replica (id, account_id, url, event_types, status, version, secrets)
                VALUES (:id, :account, :url, :types, :status, :version, :secrets::jsonb)
                ON CONFLICT (id) DO UPDATE SET url = excluded.url, event_types = excluded.event_types,
                    status = excluded.status, version = excluded.version, secrets = excluded.secrets, updated_at = now()
                WHERE endpoint_replica.version < excluded.version""")
                .param("id", e.id()).param("account", e.accountId()).param("url", e.url())
                .param("types", e.eventTypes().toArray(String[]::new)).param("status", e.status())
                .param("version", e.version()).param("secrets", json.writeValueAsString(e.secrets()))
                .update();
    }

    /** Active endpoints of this account subscribed to this event type: never another account's. */
    public List<Endpoint> subscribers(String accountId, String eventType) {
        return jdbc.sql("""
                SELECT * FROM endpoint_replica
                WHERE account_id = :account AND status = 'ACTIVE' AND :type = ANY (event_types)""")
                .param("account", accountId).param("type", eventType).query(this::endpoint).list();
    }

    public Optional<Endpoint> find(UUID id) {
        return jdbc.sql("SELECT * FROM endpoint_replica WHERE id = :id").param("id", id).query(this::endpoint).optional();
    }

    private Endpoint endpoint(ResultSet rs, int row) throws SQLException {
        return new Endpoint(rs.getObject("id", UUID.class), rs.getString("account_id"), rs.getString("url"),
                List.of((String[]) rs.getArray("event_types").getArray()), rs.getString("status"),
                rs.getLong("version"), json.readValue(rs.getString("secrets"), SECRETS));
    }
}
