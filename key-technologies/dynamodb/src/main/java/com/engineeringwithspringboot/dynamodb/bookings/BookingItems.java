package com.engineeringwithspringboot.dynamodb.bookings;

import static com.engineeringwithspringboot.dynamodb.bookings.BookingStore.s;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/** The three writes of a booking, shared by both strategies so that only how they are sent differs. */
final class BookingItems {

    private static final SecureRandom RANDOM = new SecureRandom();

    static String newCode() {
        var bytes = new byte[5];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().withUpperCase().formatHex(bytes);
    }

    static Map<String, AttributeValue> eventKey(String eventId) {
        return Map.of("event_id", s(eventId));
    }

    static final String TAKE_SEAT = "SET seats_left = seats_left - :one";
    static final String SEAT_LEFT = "seats_left > :zero";
    /** On a failed seat condition, DynamoDB returns the event as it was: none at all means it was never opened. */
    static boolean noSuchEvent(Map<String, AttributeValue> eventAsSeen) {
        return eventAsSeen == null || eventAsSeen.isEmpty();
    }

    static final Map<String, AttributeValue> SEAT_VALUES =
            Map.of(":one", AttributeValue.fromN("1"), ":zero", AttributeValue.fromN("0"));

    static Map<String, AttributeValue> booking(String eventId, String buyerId, String code) {
        return Map.of("event_id", s(eventId), "buyer_id", s(buyerId), "code", s(code));
    }

    static Map<String, AttributeValue> confirmation(String eventId, String buyerId, String code) {
        return Map.of("code", s(code), "event_id", s(eventId), "buyer_id", s(buyerId));
    }

    /** Put only if no item has this key yet. */
    static final String NEW_ITEM = "attribute_not_exists(event_id)";
    static final String NEW_CODE = "attribute_not_exists(code)";

    private BookingItems() {
    }
}
