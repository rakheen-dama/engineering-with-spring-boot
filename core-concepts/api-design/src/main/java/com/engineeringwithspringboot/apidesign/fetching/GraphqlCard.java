package com.engineeringwithspringboot.apidesign.fetching;

import java.net.URI;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** One GraphQL query that names exactly the four fields, across the event-venue relationship. */
@Component("graphql")
class GraphqlCard implements CardFetch {

    static final String QUERY = """
            query Card($id: ID!) {
              event(id: $id) { name startsAt lowestPrice venue { name } }
            }""";

    private final JsonMapper json;

    GraphqlCard(JsonMapper json) {
        this.json = json;
    }

    @Override
    public EventCard load(URI api, long eventId, Wire wire) {
        var request = json.writeValueAsString(Map.of("query", QUERY, "variables", Map.of("id", eventId)));
        var event = json.readTree(wire.postJson(api.resolve("/graphql"), request)).get("data").get("event");
        var price = event.get("lowestPrice");
        return new EventCard(event.get("name").asString(), java.time.OffsetDateTime.parse(event.get("startsAt").asString()).toInstant(),
                event.get("venue").get("name").asString(), price.isNull() ? null : price.decimalValue());
    }
}
