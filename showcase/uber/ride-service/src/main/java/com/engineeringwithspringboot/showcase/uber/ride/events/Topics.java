package com.engineeringwithspringboot.showcase.uber.ride.events;

import com.engineeringwithspringboot.showcase.uber.ride.RideProperties;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Declares this service's topics, as their readers do with the same settings: whoever comes first (contracts/events.md). In the
 * background and again until Kafka answers, because a start never waits for it; and once more if one of them is lost while the
 * service runs. Off where topics are managed elsewhere.
 */
@Component
class Topics {

    private final KafkaAdmin kafka;
    private final RideProperties.Topics topics;
    private final Broker broker;
    private volatile boolean declared;

    Topics(KafkaAdmin kafka, Broker broker, RideProperties properties) {
        this.kafka = kafka;
        this.broker = broker;
        this.topics = properties.topics();
        this.declared = !topics.create();
    }

    /** Until then nothing is sent. */
    boolean declared() {
        return declared;
    }

    /** One of them isn't there any more. */
    void lost() {
        declared = !topics.create();
    }

    @Scheduled(fixedDelay = 5_000)
    void declare() {
        if (declared) {
            return;
        }
        try {
            kafka.createOrModifyTopics(topic(topics.requests(), Duration.ofHours(1)), topic(topics.updates(), Duration.ofHours(1)),
                    topic(topics.drivers(), Duration.ofHours(24)));
            declared = true;
            broker.log().answered();
        } catch (RuntimeException e) {
            broker.log().failed(e);
        }
    }

    private NewTopic topic(String name, Duration kept) {
        return TopicBuilder.name(name).partitions(topics.partitions()).replicas(topics.replicas())
                .config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(kept.toMillis())).build();
    }
}
