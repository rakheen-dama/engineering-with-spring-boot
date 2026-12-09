package com.engineeringwithspringboot.kafka.poison;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * ❌ Retries a failing record where it stands until it works ({@code retryInPlaceFactory}: unlimited
 * attempts, 500 ms apart). Fine for a gateway that is down for a moment. A record that can never work
 * blocks its partition for good: the consumer cannot move past it, and every later scan on that
 * partition waits behind it. (Spring Kafka's default, 10 attempts then skip, is the other trap: it
 * logs the record and moves on, and the scan is gone.)
 */
@Component("retry-in-place")
class RetryInPlace implements NotificationPipeline {

    static final String TOPIC = "notify-in-place";

    private final Notifier notifier;

    RetryInPlace(Notifier notifier) {
        this.notifier = notifier;
    }

    @KafkaListener(id = "notify-in-place", topics = TOPIC, groupId = "notify-in-place",
            containerFactory = "retryInPlaceFactory")
    void onScan(ConsumerRecord<String, String> record) {
        notifier.notify(TOPIC, record.value());
    }

    @Override
    public String topic() {
        return TOPIC;
    }

    @Override
    public String groupId() {
        return "notify-in-place";
    }

    @Override
    public Optional<String> deadLetterTopic() {
        return Optional.empty();
    }
}
