package com.engineeringwithspringboot.apidesign.inventory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * ❌ JSON over HTTP/1.1, one kept-alive connection: every seat travels as {@code {"ticketId":10042,"available":true}},
 * field names and all, and every request repeats its headers in full.
 */
@Component("rest-json")
class RestJsonSeats implements SeatChecker {

    record SeatCheck(long eventId, List<Long> ticketIds) {
    }

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final JsonMapper json;
    private final InventoryProperties properties;

    RestJsonSeats(JsonMapper json, InventoryProperties properties) {
        this.json = json;
        this.properties = properties;
    }

    @Override
    public Map<Long, Boolean> check(long eventId, List<Long> ticketIds) {
        var request = HttpRequest.newBuilder(URI.create(properties.httpBase() + "/internal/seats/check"))
                .header("Content-Type", "application/json").header("X-Api-Key", properties.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(new SeatCheck(eventId, ticketIds))))
                .build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) throw new IllegalStateException("inventory answered " + response.statusCode());
            var seats = new LinkedHashMap<Long, Boolean>();
            for (var seat : json.readTree(response.body()).get("seats")) {
                seats.put(seat.get("ticketId").asLong(), seat.get("available").asBoolean());
            }
            return seats;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
