package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.stream;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * A change of a {@code payment_intents} row, as Debezium reads it from the write-ahead log (contracts/events.md): the
 * columns this service needs, and no word about the others.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record IntentChange(String op, Row before, Row after, Source source) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Row(String id, @JsonProperty("merchant_id") String merchantId, Long amount, String currency, String status,
               @JsonProperty("last_error") String lastError, String traceparent) {
    }

    /** {@code lsn}: its position in the write-ahead log; {@code committedMs}: when it was committed. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Source(Long lsn, @JsonProperty("ts_ms") Long committedMs) {
    }

    /** Not a change this service can read, now or on any later try. The message says what, never the value. */
    static final class Unreadable extends RuntimeException {
        Unreadable(String what) {
            super(what, null, false, false);
        }
    }

    static IntentChange parse(JsonMapper json, String value) {
        IntentChange change;
        try {
            change = json.readValue(value, IntentChange.class);
        } catch (JacksonException e) {
            throw new Unreadable("not a change event (" + e.getClass().getSimpleName() + ")");
        }
        if (change == null) {
            throw new Unreadable("not a change event (null)");
        }
        require(change.op, "op");
        if (change.written()) {
            require(change.source, "source");
            require(change.source.lsn, "source.lsn");
            require(change.source.committedMs, "source.ts_ms");
            require(change.after, "after");
            require(change.after.id, "after.id");
            require(change.after.merchantId, "after.merchant_id");
            require(change.after.amount, "after.amount");
            require(change.after.currency, "after.currency");
            require(change.after.status, "after.status");
        }
        return change;
    }

    private static void require(Object value, String field) {
        if (value == null) {
            throw new Unreadable(field + " is missing");
        }
    }

    /**
     * A row someone inserted or updated. Not a snapshot's read ({@code r}): nobody knows what merchants were already
     * told about those, and silence is better than a flood.
     */
    private boolean written() {
        return op.equals("c") || op.equals("u");
    }

    /** What merchants are told about this change, or null if nothing: the status didn't change, or it says nothing yet. */
    String eventType() {
        if (!written() || before != null && after.status.equals(before.status)) {
            return null;
        }
        return switch (after.status) {
            case "processing" -> "payment_intent.processing";
            case "succeeded" -> "payment_intent.succeeded";
            case "canceled" -> "payment_intent.canceled";
            case "requires_payment_method" -> after.lastError == null ? null : "payment_intent.payment_failed";
            default -> throw new Unreadable("after.status is one this service doesn't know");
        };
    }
}
