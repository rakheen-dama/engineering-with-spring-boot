package com.engineeringwithspringboot.showcase.webhooks.delivery.events;

import java.time.Instant;
import tools.jackson.databind.json.JsonMapper;

/**
 * The fields of an event this service routes and files by. The rest of the payload is opaque here: it is stored
 * and sent byte for byte (spec: contracts/events/order-event.schema.json in the lesson module).
 *
 * @param subject   what the event is about ({@code data.orderId}), for finding an order's deliveries; may be null
 * @param timestamp when it happened, by the producer's clock; may be null
 */
public record IncomingEvent(String id, String type, String accountId, String subject, Instant timestamp) {

    static IncomingEvent parse(JsonMapper json, String payload) {
        var node = json.readTree(payload);
        var subject = node.path("data").path("orderId").asString(null);
        var at = node.path("timestamp").asString(null);
        Instant timestamp;
        try {
            timestamp = at == null ? null : Instant.parse(at);
        } catch (RuntimeException e) {
            timestamp = null;
        }
        return new IncomingEvent(node.required("id").asString(), node.required("type").asString(),
                node.required("accountId").asString(), subject, timestamp);
    }
}
