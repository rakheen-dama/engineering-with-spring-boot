package com.engineeringwithspringboot.showcase.uber.matching.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** An offer was declined, or a search has ended (contracts/events/ride-update.schema.json). */
@JsonIgnoreProperties(ignoreUnknown = true)
record RideUpdate(Type type, UUID rideId, UUID offerId) {

    enum Type { DECLINED, MATCHED, CANCELLED, NO_DRIVERS }

    static RideUpdate read(JsonMapper json, String value) {
        return Unreadable.orThrow(json, value, RideUpdate.class,
                event -> event.type != null && event.rideId != null && (event.type != Type.DECLINED || event.offerId != null));
    }
}
