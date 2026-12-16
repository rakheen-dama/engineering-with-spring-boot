package com.engineeringwithspringboot.digitalwallet.notification;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code wallet.transactions} (the wallet's outbox, relayed): one notification per transaction and user account. */
@Component
class TransactionListener {

    private final Notifications notifications;
    private final JsonMapper json;

    TransactionListener(Notifications notifications, JsonMapper json) {
        this.notifications = notifications;
        this.json = json;
    }

    @KafkaListener(topics = "${notification.topic}", groupId = "${notification.group}")
    void on(String payload) {
        notifications.store(json.readValue(payload, Notifications.Notice.class));
    }
}
