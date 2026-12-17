package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The delivery log is kept for {@code delivery.retention} (30 days, as Stripe keeps events), then deleted: finished
 * deliveries and their attempts, then events no delivery refers to any more. Unfinished deliveries are never
 * deleted. Idempotent, so it doesn't matter that every instance runs it.
 */
@Component
class Retention {

    private static final Logger log = LoggerFactory.getLogger(Retention.class);

    private final JdbcClient jdbc;
    private final DeliveryProperties properties;

    Retention(JdbcClient jdbc, DeliveryProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Scheduled(cron = "${delivery.retention-cron:0 30 3 * * *}")
    @Transactional
    public void deleteOld() {
        var keep = properties.retention().toSeconds();
        int attempts = jdbc.sql("""
                DELETE FROM attempts a USING deliveries d
                WHERE a.delivery_id = d.id AND d.finished_at < now() - make_interval(secs => :keep)""")
                .param("keep", keep).update();
        int deliveries = jdbc.sql("DELETE FROM deliveries WHERE finished_at < now() - make_interval(secs => :keep)")
                .param("keep", keep).update();
        int events = jdbc.sql("""
                DELETE FROM events e WHERE e.received_at < now() - make_interval(secs => :keep)
                  AND NOT EXISTS (SELECT 1 FROM deliveries d WHERE d.event_id = e.id)""")
                .param("keep", keep).update();
        log.info("retention: deleted {} deliveries, {} attempts, {} events older than {}", deliveries, attempts,
                events, properties.retention());
    }
}
