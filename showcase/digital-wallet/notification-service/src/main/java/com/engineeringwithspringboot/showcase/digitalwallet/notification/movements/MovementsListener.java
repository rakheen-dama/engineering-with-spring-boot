package com.engineeringwithspringboot.showcase.digitalwallet.notification.movements;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.inbox.Notifications;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Reads the wallet's movements and stores what people are told. The offset is committed after the database. */
@Component
class MovementsListener {

    private final Notifications notifications;
    private final Trouble trouble;
    private final JsonMapper json;

    MovementsListener(Notifications notifications, Trouble trouble, JsonMapper json) {
        this.notifications = notifications;
        this.trouble = trouble;
        this.json = json;
    }

    @KafkaListener(topics = "${notification.topic.name}")
    void on(ConsumerRecord<byte[], byte[]> record) {
        notifications.store(Movement.read(json, record.value()));
        trouble.over();
    }
}
