package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries.Workers;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads payment intents' changes and stores what merchants are to be told. It only writes to this service's own
 * database, never calls a merchant; the offset is committed after the database.
 */
@Component
class ChangesListener {

    private final FanOut fanOut;
    private final Workers workers;
    private final JsonMapper json;

    ChangesListener(FanOut fanOut, Workers workers, JsonMapper json) {
        this.fanOut = fanOut;
        this.workers = workers;
        this.json = json;
    }

    @KafkaListener(topics = "${webhooks.topic}")
    void on(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            return;                                 // a tombstone, after a delete
        }
        var change = IntentChange.parse(json, record.value());
        var type = change.eventType();
        if (type == null) {
            return;
        }
        var event = WebhookEvent.of(change, type);
        if (fanOut.store(event, json.writeValueAsString(event), change.after().merchantId(),
                change.after().traceparent()) > 0) {
            workers.wake();
        }
    }
}
