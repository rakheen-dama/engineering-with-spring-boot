package com.engineeringwithspringboot.apidesign.fetching;

import java.net.URI;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Sparse fields and an embedded venue: {@code GET /events/1?fields=name,startsAt,lowestPrice&expand=venue}. */
@Component("rest-expand")
class RestExpand implements CardFetch {

    private final JsonMapper json;

    RestExpand(JsonMapper json) {
        this.json = json;
    }

    @Override
    public EventCard load(URI api, long eventId, Wire wire) {
        var event = json.readTree(wire.get(api.resolve(
                "/events/" + eventId + "?fields=name,startsAt,lowestPrice&expand=venue")));
        var price = event.get("lowestPrice");
        return new EventCard(event.get("name").asString(), java.time.OffsetDateTime.parse(event.get("startsAt").asString()).toInstant(),
                event.get("venue").get("name").asString(), price.isNull() ? null : price.decimalValue());
    }
}
