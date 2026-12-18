package com.engineeringwithspringboot.showcase.digitalwallet.wallet.outbox;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.WalletProperties;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.stereotype.Component;

/**
 * The topic the events go to. The relay declares it before its first batch, so a start never waits for Kafka.
 * notification-service declares it too, with the same settings: whoever comes first.
 */
@Component
class MovementsTopic {

    private final WalletProperties.Topic topic;
    private final KafkaAdmin kafka;
    private boolean declared;

    MovementsTopic(WalletProperties properties, KafkaAdmin kafka) {
        this.topic = properties.topic();
        this.kafka = kafka;
        this.declared = !topic.create();
    }

    String name() {
        return topic.name();
    }

    /** Once per process; fails while Kafka is away. */
    synchronized void declare() {
        if (declared) {
            return;
        }
        kafka.createOrModifyTopics(TopicBuilder.name(topic.name()).partitions(topic.partitions()).replicas(topic.replicas())
                .config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(topic.retention().toMillis())).build());
        declared = true;
    }
}
