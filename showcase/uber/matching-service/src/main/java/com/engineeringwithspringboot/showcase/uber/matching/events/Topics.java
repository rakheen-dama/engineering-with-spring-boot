package com.engineeringwithspringboot.showcase.uber.matching.events;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.support.OutageLog;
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
 * Declares the topics this service reads, as ride-service does with the same settings: whoever comes first (contracts/events.md).
 * In the background and again until Kafka answers, because a start never waits for it. Off where topics are managed elsewhere.
 */
@Component
class Topics {

    private static final Logger log = LoggerFactory.getLogger(Topics.class);

    private final KafkaAdmin kafka;
    private final MatchingProperties.Topics topics;
    private final OutageLog outages = new OutageLog(log, "Kafka, to declare the topics,");
    private boolean declared;

    Topics(KafkaAdmin kafka, MatchingProperties properties) {
        this.kafka = kafka;
        this.topics = properties.topics();
        this.declared = !topics.create();
    }

    @Scheduled(fixedDelay = 5_000)
    void declare() {
        if (declared) {
            return;
        }
        try {
            kafka.createOrModifyTopics(topic(topics.requests(), Duration.ofHours(1)), topic(topics.updates(), Duration.ofHours(1)));
            declared = true;
            outages.answered();
        } catch (RuntimeException e) {
            outages.failed(e);
        }
    }

    private NewTopic topic(String name, Duration kept) {
        return TopicBuilder.name(name).partitions(topics.partitions()).replicas(topics.replicas())
                .config(TopicConfig.RETENTION_MS_CONFIG, String.valueOf(kept.toMillis())).build();
    }
}
