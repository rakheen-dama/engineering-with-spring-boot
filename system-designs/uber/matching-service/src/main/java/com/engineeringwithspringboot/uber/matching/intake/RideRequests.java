package com.engineeringwithspringboot.uber.matching.intake;

import com.engineeringwithspringboot.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.uber.matching.MatchingProperties.Intake;
import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.engine.Engine;
import com.engineeringwithspringboot.uber.matching.engine.ThreadEngine;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 6: the queue of ride requests, and when one of them may be ticked off. Kafka keeps one position per
 * partition: committing it says "everything before this is done".
 * <ul>
 *   <li>{@code commit-after-match} ❌: when a driver has been found. Nothing gets lost, and the riders behind this one
 *       in the partition wait while a person looks at their phone.</li>
 *   <li>{@code commit-after-start}: when somebody durable has taken it over. That takes milliseconds.</li>
 * </ul>
 */
@Component
class RideRequests {

    private final Engine engine;
    private final MatchingProperties properties;
    private final JsonMapper json;

    RideRequests(Engine engine, MatchingProperties properties, JsonMapper json) {
        this.engine = engine;
        this.properties = properties;
        this.json = json;
    }

    @KafkaListener(id = "requests", topics = "${matching.topics.requests}", groupId = "${matching.group}",
            concurrency = "${matching.topics.partitions}")
    void onRequest(String event) {
        var ride = json.readValue(event, RideRequest.class);
        if (properties.intake() == Intake.COMMIT_AFTER_MATCH) {
            ((ThreadEngine) engine).match(ride);
        } else {
            engine.start(ride);
        }
    }
}
