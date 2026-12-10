package com.engineeringwithspringboot.cdc.shipping;

import com.engineeringwithspringboot.cdc.Change;
import com.engineeringwithspringboot.cdc.ShopConnector;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ❌ The row trigger, made idempotent: remember each change's log position (LSN) and skip one already handled,
 * in the same transaction as queueing the email. That stops redeliveries. It cannot stop the data repair: the
 * repair is a different write at a different position in the log, so there is nothing to deduplicate.
 */
@Component("row-dedup")
class RowDedup implements ShipmentEmails {

    private final EmailQueue emails;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ObjectProvider<DeliveryHook> hook;

    RowDedup(EmailQueue emails, JdbcClient jdbc, TransactionTemplate tx, ObjectProvider<DeliveryHook> hook) {
        this.emails = emails;
        this.jdbc = jdbc;
        this.tx = tx;
        this.hook = hook;
    }

    @Override
    public String name() {
        return "row-dedup";
    }

    @Override
    public String topic() {
        return ShopConnector.topic("orders");
    }

    @KafkaListener(id = "row-dedup", groupId = "row-dedup", topics = "shop.public.orders")
    void on(ConsumerRecord<String, String> record) {
        if (record.value() == null) return;
        var change = Change.parse(record.value());
        if (!RowTrigger.becameShipped(change)) return;
        long orderId = change.after().path("id").asLong();
        tx.executeWithoutResult(status -> {
            int first = jdbc.sql("INSERT INTO handled_positions (consumer, lsn) VALUES (:consumer, :lsn) ON CONFLICT DO NOTHING")
                    .param("consumer", name()).param("lsn", change.lsn()).update();
            if (first == 1) emails.shippingEmail(name(), orderId);
        });
        hook.ifAvailable(h -> h.afterHandled(name(), orderId));
    }
}
