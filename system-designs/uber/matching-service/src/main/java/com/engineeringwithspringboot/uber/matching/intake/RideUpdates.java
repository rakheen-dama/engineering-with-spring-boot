package com.engineeringwithspringboot.uber.matching.intake;

import com.engineeringwithspringboot.uber.matching.engine.Engine;
import com.engineeringwithspringboot.uber.matching.lock.OfferLock;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * What became of offers and rides, from ride-service. These only make matching quicker: without them a declined offer
 * is noticed when its window ends, and a closed ride when ride-service refuses the next offer for it.
 */
@Component
class RideUpdates {

    record RideUpdate(String type, UUID rideId, UUID offerId, String driverId) {
    }

    private final Engine engine;
    private final OfferLock lock;
    private final JsonMapper json;

    RideUpdates(Engine engine, OfferLock lock, JsonMapper json) {
        this.engine = engine;
        this.lock = lock;
        this.json = json;
    }

    @KafkaListener(id = "updates", topics = "${matching.topics.updates}", groupId = "${matching.group}-updates",
            concurrency = "${matching.topics.partitions}")
    void onUpdate(String event) {
        var update = json.readValue(event, RideUpdate.class);
        if (update.offerId() != null) {
            lock.ended(update.driverId(), update.offerId());
        }
        if (update.type().equals("DECLINED")) {
            engine.declined(update.rideId(), update.offerId());
        } else {
            engine.closed(update.rideId());
        }
    }
}
