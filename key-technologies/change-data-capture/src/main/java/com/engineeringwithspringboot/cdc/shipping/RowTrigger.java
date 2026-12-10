package com.engineeringwithspringboot.cdc.shipping;

import com.engineeringwithspringboot.cdc.Change;
import com.engineeringwithspringboot.cdc.ShopConnector;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * ❌ Watch the orders table and email when a row's status changes to SHIPPED. It reads a business event into a
 * column change, and those are not the same thing: a data repair that rewrites old orders produces the very
 * same change. And a change delivered twice (at-least-once) is emailed twice.
 */
@Component("row-trigger")
class RowTrigger implements ShipmentEmails {

    private final EmailQueue emails;
    private final ObjectProvider<DeliveryHook> hook;

    RowTrigger(EmailQueue emails, ObjectProvider<DeliveryHook> hook) {
        this.emails = emails;
        this.hook = hook;
    }

    @Override
    public String name() {
        return "row-trigger";
    }

    @Override
    public String topic() {
        return ShopConnector.topic("orders");
    }

    @KafkaListener(id = "row-trigger", groupId = "row-trigger", topics = "shop.public.orders")
    void on(ConsumerRecord<String, String> record) {
        if (record.value() == null) return;
        var change = Change.parse(record.value());
        if (!becameShipped(change)) return;
        long orderId = change.after().path("id").asLong();
        emails.shippingEmail(name(), orderId);
        hook.ifAvailable(h -> h.afterHandled(name(), orderId));
    }

    static boolean becameShipped(Change change) {
        if (change.after() == null || !"SHIPPED".equals(change.after().path("status").asString())) return false;
        return change.before() == null || !"SHIPPED".equals(change.before().path("status").asString());
    }
}
