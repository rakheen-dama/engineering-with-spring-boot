package com.engineeringwithspringboot.strava.activity.publish;

import com.engineeringwithspringboot.strava.activity.domain.ActivityEvent;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 10's fix: the event is a row written by the save's own transaction, so it exists if and only if the save
 * does. It reaches Kafka at least once, keyed by athlete, so one athlete's events stay in order. The save waits for
 * neither Kafka nor leaderboard-service.
 */
public class OutboxPublisher implements Publisher {

    private final Outbox outbox;
    private final String topic;

    public OutboxPublisher(Outbox outbox, String topic) {
        this.outbox = outbox;
        this.topic = topic;
    }

    @Override
    public void changed(JdbcClient db, ActivityEvent event) {
        outbox.add(db, topic, event.athleteId(), event);
    }

    @Override
    public void committed(ActivityEvent event) {
    }
}
