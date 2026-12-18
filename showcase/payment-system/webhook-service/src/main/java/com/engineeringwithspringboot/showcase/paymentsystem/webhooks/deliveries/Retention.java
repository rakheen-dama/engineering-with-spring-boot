package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes finished deliveries with their attempts after {@code webhooks.retention}, then the events and the deleted
 * endpoints nothing names any more. Pending deliveries stay. An event's row is also what keeps a change from being sent
 * twice, so the retention must be longer than the 7 days the topic keeps its changes. Any number of instances may run it.
 */
@Component
class Retention {

    private static final Logger log = LoggerFactory.getLogger(Retention.class);
    private static final int BATCH = 1000;              // small enough for the statement timeout

    private final JdbcClient jdbc;
    private final double keepSeconds;

    Retention(JdbcClient jdbc, WebhooksProperties properties) {
        this.jdbc = jdbc;
        this.keepSeconds = properties.retention().toMillis() / 1000.0;
    }

    @Scheduled(cron = "0 45 3 * * *", zone = "UTC")
    void deleteOld() {
        int deliveries = inBatches("""
                DELETE FROM deliveries WHERE id IN (
                    SELECT id FROM deliveries WHERE finished_at < now() - make_interval(secs => :keep)
                    LIMIT :batch FOR UPDATE SKIP LOCKED)""");
        int events = inBatches("""
                DELETE FROM events WHERE id IN (
                    SELECT id FROM events e WHERE received_at < now() - make_interval(secs => :keep)
                      AND NOT EXISTS (SELECT 1 FROM deliveries d WHERE d.event_id = e.id)
                    LIMIT :batch FOR UPDATE SKIP LOCKED)""");
        int endpoints = inBatches("""
                DELETE FROM endpoints WHERE id IN (
                    SELECT id FROM endpoints p WHERE deleted_at < now() - make_interval(secs => :keep)
                      AND NOT EXISTS (SELECT 1 FROM deliveries d WHERE d.endpoint_id = p.id)
                    LIMIT :batch FOR UPDATE SKIP LOCKED)""");
        log.info("retention: {} deliveries, {} events and {} deleted endpoints removed", deliveries, events, endpoints);
    }

    private int inBatches(String sql) {
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.sql(sql).param("keep", keepSeconds).param("batch", BATCH).update();
            total += deleted;
        } while (deleted == BATCH);
        return total;
    }
}
