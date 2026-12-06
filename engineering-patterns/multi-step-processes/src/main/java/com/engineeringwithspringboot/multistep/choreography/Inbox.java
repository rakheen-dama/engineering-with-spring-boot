package com.engineeringwithspringboot.multistep.choreography;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Which events each worker has already handled. Kafka can deliver an event more than once. */
@Component
public class Inbox {

    private final JdbcClient jdbc;

    public Inbox(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean seen(String worker, UUID eventId) {
        return jdbc.sql("select exists (select 1 from processed_events where worker = :worker and event_id = :eventId)")
                .param("worker", worker)
                .param("eventId", eventId)
                .query(Boolean.class)
                .single();
    }

    public void markHandled(String worker, UUID eventId) {
        jdbc.sql("insert into processed_events (worker, event_id) values (:worker, :eventId) on conflict do nothing")
                .param("worker", worker)
                .param("eventId", eventId)
                .update();
    }
}
