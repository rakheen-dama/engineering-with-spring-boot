package com.engineeringwithspringboot.kafka.commits;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The consumer's side effect: one row per application of a scan. */
@Component
public class AppliedScans {

    private final JdbcClient jdbc;
    private final ObjectProvider<ApplyHook> hook;

    AppliedScans(JdbcClient jdbc, ObjectProvider<ApplyHook> hook) {
        this.jdbc = jdbc;
        this.hook = hook;
    }

    void apply(String topic, ParcelScan scan) {
        hook.ifAvailable(h -> h.beforeApply(scan));
        jdbc.sql("INSERT INTO applied_scan (topic, event_id) VALUES (?, ?)").params(topic, scan.eventId()).update();
    }

    /** Remembers the scan in the same transaction as applying it; false if it was already applied. */
    boolean firstTime(String consumer, ParcelScan scan) {
        return jdbc.sql("INSERT INTO processed_event (consumer, event_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(consumer, scan.eventId()).update() == 1;
    }

    public long applications(String topic) {
        return jdbc.sql("SELECT count(*) FROM applied_scan WHERE topic = ?").param(topic).query(Long.class).single();
    }

    public long distinctScans(String topic) {
        return jdbc.sql("SELECT count(DISTINCT event_id) FROM applied_scan WHERE topic = ?").param(topic).query(Long.class).single();
    }
}
