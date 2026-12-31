package com.engineeringwithspringboot.showcase.uber.matching.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.RideRequest;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** Somebody needs a driver (contracts/events/ride-request.schema.json). */
@JsonIgnoreProperties(ignoreUnknown = true)
record RideRequested(UUID rideId, Double lat, Double lng, Instant matchBy) {

    static RideRequest read(JsonMapper json, String value) {
        var event = Unreadable.orThrow(json, value, RideRequested.class, RideRequested::isWhole);
        return new RideRequest(event.rideId, event.lat, event.lng, event.matchBy);
    }

    private boolean isWhole() {
        return rideId != null && matchBy != null && lat != null && Math.abs(lat) <= 85.05112878 && lng != null && Math.abs(lng) <= 180;
    }
}
