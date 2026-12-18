package com.engineeringwithspringboot.showcase.digitalwallet.notification.movements;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Money moved, and who is to be told (contracts/events/wallet-movement.schema.json). One that isn't as the schema says
 * is {@link Unreadable}; fields it doesn't know are ignored.
 */
public record Movement(String movementId, Kind kind, String userId, long amount, String payerName, String note,
                       Instant occurredAt) {

    /** Names as in the event. */
    public enum Kind { transfer, top_up, cash_out_hold, cash_out_paid, cash_out_given_back, cash_out_returned }

    /** It can never be read, so trying again is of no use. Says what is wrong, never what was sent. */
    public static final class Unreadable extends RuntimeException {
        Unreadable(String reason) {
            super(reason, null, false, false);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Payer(String handle, String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Event(String movementId, Kind kind, String userId, Long amount, Payer payer, String note,
                         String reference, String occurredAt) {
    }

    private static final Pattern MOVEMENT = Pattern.compile("mv_[0-9A-Za-z]{24}");
    private static final Pattern USER = Pattern.compile("usr_[0-9A-Za-z]{24}");
    private static final Pattern REFERENCE = Pattern.compile("(tu|co)_[0-9A-Za-z]{24}");
    private static final Pattern UTC = Pattern.compile("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d{1,9})?Z");

    static Movement read(JsonMapper json, byte[] value) {
        if (value == null) {
            throw new Unreadable("no value");
        }
        Event event;
        try {
            event = json.readValue(value, Event.class);
        } catch (JacksonException e) {
            throw new Unreadable("not JSON, or not the fields of a movement");
        }
        if (event == null) {
            throw new Unreadable("null");
        }
        check(matches(MOVEMENT, event.movementId), "movementId");
        check(event.kind != null, "kind");
        check(matches(USER, event.userId), "userId");
        check(event.amount != null && event.amount > 0, "amount");
        if (event.kind == Kind.transfer) {
            check(event.payer != null && event.payer.handle != null && event.payer.name != null, "payer");
            check(event.reference == null, "reference");
        } else {
            check(event.payer == null, "payer");
            check(matches(REFERENCE, event.reference), "reference");
        }
        return new Movement(event.movementId, event.kind, event.userId, event.amount,
                event.payer == null ? null : event.payer.name, event.note, time(event.occurredAt));
    }

    private static Instant time(String text) {
        check(matches(UTC, text), "occurredAt");
        try {
            return Instant.parse(text);
        } catch (DateTimeException e) {
            throw new Unreadable("occurredAt is missing or not as the schema says");
        }
    }

    private static boolean matches(Pattern pattern, String text) {
        return text != null && pattern.matcher(text).matches();
    }

    private static void check(boolean fine, String field) {
        if (!fine) {
            throw new Unreadable(field + " is missing or not as the schema says");
        }
    }
}
