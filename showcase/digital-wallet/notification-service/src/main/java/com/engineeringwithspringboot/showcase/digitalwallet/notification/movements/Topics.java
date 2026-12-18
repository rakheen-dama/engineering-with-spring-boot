package com.engineeringwithspringboot.showcase.digitalwallet.notification.movements;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.NotificationProperties;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Declares the movements' topic, as wallet-service does with the same settings (whoever comes first), and the dead-letter
 * topic, which is this service's own. In the background and again until Kafka answers: a start never waits for it. Off
 * where topics are managed elsewhere.
 */
@Component
class Topics {

    private static final Logger log = LoggerFactory.getLogger(Topics.class);
    private static final Duration DEAD_LETTERS_KEPT = Duration.ofDays(30);

    private final KafkaAdmin kafka;
    private final NotificationProperties.Topic topic;
    private boolean declared;
    private boolean waiting;

    Topics(KafkaAdmin kafka, NotificationProperties properties) {
        this.kafka = kafka;
        this.topic = properties.topic();
        this.declared = !topic.create();
    }

    @Scheduled(fixedDelayString = "${notification.topic.declare-every}")
    void declare() {
        if (declared) {
            return;
        }
        try {
            kafka.createOrModifyTopics(topic(topic.name(), NotificationProperties.EVENTS_KEPT),
                    topic(topic.deadLetter(), DEAD_LETTERS_KEPT));
            declared = true;
            log.info("topics {} and {} are declared", topic.name(), topic.deadLetter());
        } catch (RuntimeException e) {
            if (!waiting) {
                waiting = true;
                log.warn("Kafka can't be reached to declare the topics; trying on quietly ({})", e.getClass().getSimpleName());
            }
        }
    }

    private NewTopic topic(String name, Duration kept) {
        return TopicBuilder.name(name).partitions(topic.partitions()).replicas(topic.replicas())
                .config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(kept.toMillis())).build();
    }
}
