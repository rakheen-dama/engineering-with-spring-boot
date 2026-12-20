package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import com.engineeringwithspringboot.showcase.strava.leaderboard.support.DatabaseLog;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Takes activity-service's events, each at least once. The position in the topic is committed after the transaction. */
@Component
class ActivityListener {

    static final String ID = "activities";

    private final Applying applying;
    private final JsonMapper json;
    private final DatabaseLog database;

    ActivityListener(Applying applying, JsonMapper json, DatabaseLog database) {
        this.applying = applying;
        this.json = json;
        this.database = database;
    }

    @KafkaListener(id = ID, idIsGroup = false, topics = "${leaderboard.topics.activities}")
    void on(ConsumerRecord<String, String> event) {
        applying.apply(ActivityEvent.read(json, event.value()).effort());
        database.answered();
    }
}
