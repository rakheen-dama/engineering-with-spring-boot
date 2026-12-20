package com.engineeringwithspringboot.showcase.strava.activity.events;

import com.engineeringwithspringboot.showcase.strava.activity.ActivityProperties;
import com.engineeringwithspringboot.showcase.strava.activity.support.OutageLog;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Kafka as the jobs see it: whether there is any point in trying now. */
@Component
class Broker {

    private final KafkaAdmin admin;
    private final KafkaTemplate<String, String> kafka;
    private final List<String> topics;
    private final OutageLog log = new OutageLog(LoggerFactory.getLogger(Broker.class), "Kafka");

    Broker(KafkaAdmin admin, KafkaTemplate<String, String> kafka, ActivityProperties properties) {
        this.admin = admin;
        this.kafka = kafka;
        this.topics = List.of(properties.topics().activities(), properties.topics().friendships());
    }

    /**
     * Asked before a transaction begins, so that none stays open while Kafka is away. The producer answers from memory while it
     * knows the topics; after a failure somebody has to ask Kafka itself.
     */
    boolean ready() {
        try {
            if (log.isAway()) {
                admin.describeTopics(topics.toArray(String[]::new));
            }
            topics.forEach(kafka::partitionsFor);
            return true;
        } catch (RuntimeException e) {
            log.failed(e);
            return false;
        }
    }

    OutageLog log() {
        return log;
    }
}
