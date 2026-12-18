package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Component;

/**
 * Declares the change stream's two topics, before Kafka Connect would create them with the first change, so that their
 * consumers find them. Boot's own declaring at startup is off: it waits for Kafka, and payments don't need Kafka.
 */
@Component
class StreamTopics {

    private static final Duration KEPT = Duration.ofDays(7);

    private final KafkaAdmin kafka;
    private final PaymentsProperties.ChangeStream stream;

    StreamTopics(KafkaAdmin kafka, PaymentsProperties properties) {
        this.kafka = kafka;
        this.stream = properties.changeStream();
    }

    void declare() {
        kafka.createOrModifyTopics(topic("payment_intents"), topic("transactions"));
    }

    private NewTopic topic(String table) {
        return TopicBuilder.name(stream.topicPrefix() + ".public." + table).partitions(stream.partitions())
                .replicas(stream.topicReplicas()).config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(KEPT.toMillis()))
                .build();
    }
}
