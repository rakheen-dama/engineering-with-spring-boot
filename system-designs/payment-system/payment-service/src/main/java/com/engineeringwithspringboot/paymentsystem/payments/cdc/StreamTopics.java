package com.engineeringwithspringboot.paymentsystem.payments.cdc;

import com.engineeringwithspringboot.paymentsystem.payments.PaymentsProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * The change stream's topics, created at startup with their partition count (Boot's KafkaAdmin creates NewTopic
 * beans). Created here rather than by Kafka Connect on the first change, so that consumers started earlier find them.
 * Keyed by PaymentIntent id: every change of one payment lands in one partition, in commit order.
 */
@Configuration
@ConditionalOnProperty(name = "payments.cdc.enabled", havingValue = "true")
class StreamTopics {

    @Bean
    KafkaAdmin.NewTopics changeStreamTopics(PaymentsProperties properties) {
        var cdc = properties.cdc();
        return new KafkaAdmin.NewTopics(topic(cdc, "payment_intents"), topic(cdc, "transactions"));
    }

    private static NewTopic topic(PaymentsProperties.Cdc cdc, String table) {
        return TopicBuilder.name(cdc.topicPrefix() + ".public." + table).partitions(cdc.partitions()).replicas(1).build();
    }
}
