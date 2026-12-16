package com.engineeringwithspringboot.paymentsystem.webhooks;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Webhook events from a PaymentIntent's state, in the shape merchants receive them. */
final class Events {

    record Event(String id, String type, String payload) {
    }

    private Events() {
    }

    /** The event type for an intent now in {@code status}, or null for a change merchants aren't told about. */
    static String type(String status, String lastError) {
        return switch (status) {
            case "processing" -> "payment_intent.processing";
            case "succeeded" -> "payment_intent.succeeded";
            case "canceled" -> "payment_intent.canceled";
            case "requires_payment_method" -> lastError == null ? null : "payment_intent.payment_failed";
            default -> null;
        };
    }

    /**
     * An event about {@code intent} (its fields as the change stream or payment-service gave them). {@code id} is
     * derived from what it's about ({@code version}: the change's WAL position), so the same change always makes the
     * same event id, and a merchant can drop one it has seen.
     */
    static Event of(JsonMapper json, String type, JsonNode intent, String version, Instant created) {
        var object = new LinkedHashMap<String, Object>();
        object.put("id", text(intent, "id"));
        object.put("object", "payment_intent");
        object.put("amount", intent.path("amount").asLong());
        object.put("currency", text(intent, "currency"));
        object.put("status", text(intent, "status"));
        object.put("lastError", text(intent, "last_error") != null ? text(intent, "last_error") : text(intent, "lastError"));
        var id = "evt_" + sha256(text(intent, "id") + "|" + version).substring(0, 24);
        var event = new LinkedHashMap<String, Object>();
        event.put("id", id);
        event.put("type", type);
        event.put("created", created.getEpochSecond());
        event.put("data", Map.of("object", object));
        return new Event(id, type, json.writeValueAsString(event));
    }

    static String text(JsonNode node, String field) {
        var value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
