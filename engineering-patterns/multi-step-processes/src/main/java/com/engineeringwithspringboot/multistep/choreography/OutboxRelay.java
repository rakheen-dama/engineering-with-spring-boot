package com.engineeringwithspringboot.multistep.choreography;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes outbox rows to Kafka, oldest first, and marks them published only after
 * the broker acknowledged. A crash after publishing but before marking means the
 * event goes out again: at-least-once, which consumers already handle.
 * Several instances can run this at once thanks to {@code SKIP LOCKED}.
 * (A change-data-capture tool such as Debezium can replace this poller.)
 */
@Component
public class OutboxRelay {

    private final JdbcClient jdbc;
    private final OrderEvents events;
    private final TransactionTemplate transaction;

    public OutboxRelay(JdbcClient jdbc, OrderEvents events, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.events = events;
        this.transaction = transaction;
    }

    @Scheduled(fixedDelayString = "${multistep.outbox-interval}")
    public void publishPending() {
        transaction.executeWithoutResult(status -> {
            var pending = jdbc.sql("""
                            select event_id, order_id, type from outbox
                            where published_at is null
                            order by id
                            limit 100
                            for update skip locked
                            """)
                    .query((rs, n) -> new OrderEvent(
                            rs.getObject("event_id", UUID.class),
                            rs.getLong("order_id"),
                            OrderEvent.Type.valueOf(rs.getString("type"))))
                    .list();
            for (var event : pending) {
                events.send(event);
                jdbc.sql("update outbox set published_at = now() where event_id = :eventId")
                        .param("eventId", event.eventId())
                        .update();
            }
        });
    }
}
