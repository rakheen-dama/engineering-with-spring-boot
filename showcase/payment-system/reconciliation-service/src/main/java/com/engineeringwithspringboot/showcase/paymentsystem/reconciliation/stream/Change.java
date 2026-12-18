package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.stream;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One committed change of a row, as Debezium read it from payment-service's write-ahead log (contracts/events.md).
 * {@code row} is the row after it, or, for a delete, as it was before.
 */
record Change(String entity, String op, JsonNode row, long lsn, Instant committedAt) {

    static final String INTENT = "payment_intent";
    static final String TRANSACTION = "transaction";
    private static final Map<String, String> ENTITIES = Map.of("payment_intents", INTENT, "transactions", TRANSACTION);

    static Change read(JsonMapper json, String value) {
        JsonNode event;
        try {
            event = json.readTree(value);
        } catch (JacksonException e) {
            throw new UnusableRecord("not JSON");
        }
        var op = text(event, "op");
        var source = event.path("source");
        var entity = ENTITIES.get(text(source, "table"));
        if (entity == null) {
            throw new UnusableRecord("a change of another table");
        }
        var row = event.path(op.equals("d") ? "before" : "after");
        if (!row.isObject()) {
            throw new UnusableRecord("a change without its row");
        }
        return new Change(entity, op, row, number(source, "lsn"), Instant.ofEpochMilli(number(source, "ts_ms")));
    }

    boolean deleted() {
        return op.equals("d");
    }

    boolean ofTransaction() {
        return entity.equals(TRANSACTION);
    }

    String id() {
        return text("id");
    }

    String paymentIntentId() {
        return text(ofTransaction() ? "payment_intent_id" : "id");
    }

    String text(String column) {
        return text(row, column);
    }

    String textOrNull(String column) {
        var value = row.path(column);
        return value.isString() ? value.asString() : null;
    }

    long number(String column) {
        return number(row, column);
    }

    Instant time(String column) {
        try {
            return Instant.parse(text(column));
        } catch (DateTimeException e) {
            throw new UnusableRecord(column + " is not a time");
        }
    }

    private static String text(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isString()) {
            throw new UnusableRecord("no text in " + field);
        }
        return value.asString();
    }

    private static long number(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new UnusableRecord("no whole number in " + field);
        }
        return value.asLong();
    }
}
