package com.engineeringwithspringboot.kafka.poison;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Non-blocking retries. A record that fails is re-published to a retry topic (one per delay:
 * {@code notify-retry-retry-250}, {@code -500}, {@code -1000}) and the main consumer moves on. After four
 * attempts, or at once for a record that is not a scan, it goes to the dead-letter topic
 * {@code notify-retry-dlt} with the exception in its headers, for a person or a repair job to look at.
 * The price: a retried scan is processed after later scans of the same parcel. Per-parcel order is gone
 * for retried records.
 */
@Component("retry-topics")
class RetryTopics implements NotificationPipeline {

    static final String TOPIC = "notify-retry";

    private final Notifier notifier;

    RetryTopics(Notifier notifier) {
        this.notifier = notifier;
    }

    @RetryableTopic(attempts = "4", backOff = @BackOff(delay = 250, multiplier = 2),
            exclude = UnreadableScanException.class, numPartitions = "3", replicationFactor = "3")
    @KafkaListener(id = "notify-retry", topics = TOPIC, groupId = "notify-retry")
    void onScan(ConsumerRecord<String, String> record) {
        notifier.notify(TOPIC, record.value());
    }

    @Override
    public String topic() {
        return TOPIC;
    }

    @Override
    public String groupId() {
        return "notify-retry";
    }

    @Override
    public Optional<String> deadLetterTopic() {
        return Optional.of(TOPIC + "-dlt");
    }
}
