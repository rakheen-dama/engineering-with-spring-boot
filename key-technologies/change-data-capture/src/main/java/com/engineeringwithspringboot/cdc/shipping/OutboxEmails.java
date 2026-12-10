package com.engineeringwithspringboot.cdc.shipping;

import com.engineeringwithspringboot.cdc.Change;
import com.engineeringwithspringboot.cdc.ShopConnector;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ✅ Consume the outbox, not the orders table. An {@code OrderShipped} row exists only because the application
 * shipped an order (see {@link Orders#ship}); a data repair writes none. Its {@code event_id} is a business
 * identity, so a redelivered event is recognised and skipped. CDC is still the transport: it carries an
 * explicit event instead of a column we have to interpret.
 */
@Component("outbox")
class OutboxEmails implements ShipmentEmails {

    private final EmailQueue emails;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ObjectProvider<DeliveryHook> hook;

    OutboxEmails(EmailQueue emails, JdbcClient jdbc, TransactionTemplate tx, ObjectProvider<DeliveryHook> hook) {
        this.emails = emails;
        this.jdbc = jdbc;
        this.tx = tx;
        this.hook = hook;
    }

    @Override
    public String name() {
        return "outbox";
    }

    @Override
    public String topic() {
        return ShopConnector.topic("outbox_events");
    }

    @KafkaListener(id = "outbox", groupId = "outbox", topics = "shop.public.outbox_events")
    void on(ConsumerRecord<String, String> record) {
        if (record.value() == null) return;
        var event = Change.parse(record.value()).after();
        if (event == null || !"OrderShipped".equals(event.path("event_type").asString())) return;
        var eventId = UUID.fromString(event.path("event_id").asString());
        long orderId = event.path("aggregate_id").asLong();
        tx.executeWithoutResult(status -> {
            int first = jdbc.sql("INSERT INTO handled_events (consumer, event_id) VALUES (:consumer, :eventId) ON CONFLICT DO NOTHING")
                    .param("consumer", name()).param("eventId", eventId).update();
            if (first == 1) emails.shippingEmail(name(), orderId);
        });
        hook.ifAvailable(h -> h.afterHandled(name(), orderId));
    }
}
