package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import com.engineeringwithspringboot.showcase.strava.leaderboard.LeaderboardProperties;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.OutageLog;
import java.time.Duration;
import org.apache.kafka.common.config.TopicConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Declares the activities' topic, as activity-service does with the same settings: whoever comes first. In the background and
 * again until Kafka answers, because a start never waits for it. Off where topics are managed elsewhere.
 */
@Component
class Topics {

    private static final Logger log = LoggerFactory.getLogger(Topics.class);

    private static final Duration KEPT = Duration.ofDays(7);

    private final KafkaAdmin kafka;
    private final LeaderboardProperties.Topics topics;
    private final OutageLog outages = new OutageLog(log, "Kafka, to declare the topic,");
    private boolean declared;

    Topics(KafkaAdmin kafka, LeaderboardProperties properties) {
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
            kafka.createOrModifyTopics(TopicBuilder.name(topics.activities()).partitions(topics.partitions()).replicas(topics.replicas())
                    .config(TopicConfig.RETENTION_MS_CONFIG, Long.toString(KEPT.toMillis())).build());
            declared = true;
            outages.answered();
        } catch (RuntimeException e) {
            outages.failed(e);
        }
    }
}
