package com.engineeringwithspringboot.showcase.digitalwallet.wallet.outbox;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.TraceContexts;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Events on their way to Kafka. One is written in its movement's own transaction, so it is sent if, and only if, the
 * money moved, and whether Kafka or its readers are there makes no difference to the movement.
 */
@Component
public class Outbox {

    /** What Kafka doesn't have yet. {@code oldestAt} is null when that is nothing. */
    public record Backlog(long waiting, Instant oldestAt) {
    }

    private final JdbcClient db;
    private final JsonMapper json;
    private final TraceContexts traces;

    Outbox(JdbcClient db, JsonMapper json, TraceContexts traces) {
        this.db = db;
        this.json = json;
        this.traces = traces;
    }

    /** Keyed by the one person it is for, so each gets theirs in the order they happened. */
    public void add(MovementEvent event) {
        db.sql("INSERT INTO outbox (message_key, payload, traceparent) VALUES (:key, :payload, :trace)")
                .param("key", event.userId()).param("payload", json.writeValueAsString(event))
                .param("trace", traces.current()).update();
    }

    public Backlog backlog() {
        return db.sql("SELECT count(*) AS waiting, min(created_at) AS oldest_at FROM outbox WHERE sent_at IS NULL")
                .query(Backlog.class).single();
    }
}
