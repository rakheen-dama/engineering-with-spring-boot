package com.engineeringwithspringboot.apidesign.fetching;

import java.math.BigDecimal;
import java.net.URI;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * ❌ The endpoints as they are: the event (with all 2,000 seats, to find the lowest price) and then its venue (for
 * the venue's name). Over-fetching and under-fetching in one screen: two round trips, ~150 KB for four fields.
 */
@Component("rest-fixed")
class RestFixed implements CardFetch {

    private final JsonMapper json;

    RestFixed(JsonMapper json) {
        this.json = json;
    }

    @Override
    public EventCard load(URI api, long eventId, Wire wire) {
        var event = json.readTree(wire.get(api.resolve("/events/" + eventId)));
        var venue = json.readTree(wire.get(api.resolve("/venues/" + event.get("venueId").asLong())));
        BigDecimal lowest = null;
        for (var ticket : event.get("tickets")) {
            if (!ticket.get("available").asBoolean()) continue;
            var price = ticket.get("price").decimalValue();
            if (lowest == null || price.compareTo(lowest) < 0) lowest = price;
        }
        return new EventCard(event.get("name").asString(), java.time.OffsetDateTime.parse(event.get("startsAt").asString()).toInstant(),
                venue.get("name").asString(), lowest);
    }
}
