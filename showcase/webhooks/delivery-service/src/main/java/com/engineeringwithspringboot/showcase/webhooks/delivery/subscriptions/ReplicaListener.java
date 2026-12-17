package com.engineeringwithspringboot.showcase.webhooks.delivery.subscriptions;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Keeps the replica: every endpoint snapshot from {@code webhook.subscriptions} (compacted, keyed by endpoint). */
@Component
class ReplicaListener {

    private final Replica replica;
    private final JsonMapper json;

    ReplicaListener(Replica replica, JsonMapper json) {
        this.replica = replica;
        this.json = json;
    }

    @KafkaListener(topics = "${delivery.topics.subscriptions}", groupId = "${delivery.groups.replica}")
    void on(ConsumerRecord<String, String> record) {
        replica.apply(json.readValue(record.value(), Endpoint.class));
    }
}
