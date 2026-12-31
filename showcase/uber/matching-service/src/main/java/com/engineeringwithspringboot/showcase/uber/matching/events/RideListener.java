package com.engineeringwithspringboot.showcase.uber.matching.events;

import com.engineeringwithspringboot.showcase.uber.matching.temporal.Searches;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * What ride-service says. An event is done with once Temporal has it: that takes milliseconds, and nobody behind it in the partition
 * waits while a driver looks at their phone.
 */
@Component
class RideListener {

    private final Searches searches;
    private final JsonMapper json;

    RideListener(Searches searches, JsonMapper json) {
        this.searches = searches;
        this.json = json;
    }

    @KafkaListener(topics = "${matching.topics.requests}", concurrency = "${matching.topics.partitions}")
    void requested(ConsumerRecord<String, String> event) {
        searches.start(RideRequested.read(json, event.value()));
    }

    /** They only save time: who misses one finds out from the next offer's refusal, or when the offer ends. */
    @KafkaListener(topics = "${matching.topics.updates}", groupId = "${spring.kafka.consumer.group-id}-updates",
            concurrency = "${matching.topics.partitions}")
    void updated(ConsumerRecord<String, String> event) {
        var update = RideUpdate.read(json, event.value());
        switch (update.type()) {
            case DECLINED -> searches.declined(update.rideId(), update.offerId());
            case MATCHED, CANCELLED, NO_DRIVERS -> searches.closed(update.rideId());
        }
    }
}
