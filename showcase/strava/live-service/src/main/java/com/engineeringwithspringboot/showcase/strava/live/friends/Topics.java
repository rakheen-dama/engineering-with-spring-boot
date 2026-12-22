package com.engineeringwithspringboot.showcase.strava.live.friends;

import com.engineeringwithspringboot.showcase.strava.live.LiveProperties;
import com.engineeringwithspringboot.showcase.strava.live.support.OutageLog;
import org.apache.kafka.common.config.TopicConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Declares the friendships' topic, as activity-service does with the same settings: whoever comes first. In the background and
 * again until Kafka answers, because a start never waits for it. Off where topics are managed elsewhere.
 */
@Component
class Topics {

    private static final Logger log = LoggerFactory.getLogger(Topics.class);

    private final KafkaAdmin kafka;
    private final LiveProperties.Topics topics;
    private final OutageLog outages = new OutageLog(log, "Kafka, to declare the topic,");
    private boolean declared;

    Topics(KafkaAdmin kafka, LiveProperties properties) {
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
            kafka.createOrModifyTopics(TopicBuilder.name(topics.friendships()).partitions(1).replicas(topics.replicas())
                    .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT).build());
            declared = true;
            outages.answered();
        } catch (RuntimeException e) {
            outages.failed(e);
        }
    }
}
