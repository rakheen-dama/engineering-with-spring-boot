package com.engineeringwithspringboot.webhooks.delivery.events;

import tools.jackson.databind.json.JsonMapper;

/**
 * The fields of an event this service routes by. The rest of the payload is opaque here: it is stored and sent
 * byte for byte. (Spec: {@code contracts/events/order-event.schema.json}.)
 */
public record IncomingEvent(String id, String type, String accountId) {

    static IncomingEvent parse(JsonMapper json, String payload) {
        var node = json.readTree(payload);
        return new IncomingEvent(node.required("id").asString(), node.required("type").asString(),
                node.required("accountId").asString());
    }
}
