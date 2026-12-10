package com.engineeringwithspringboot.apidesign.versioning;

/**
 * Version 2: {@code "price": {"amount": "45.00", "currency": "ZAR"}}. The amount is a string so no client parses
 * money into a float. Same field name, different meaning: a breaking change.
 */
public record TicketV2(long id, long eventId, String section, String seat, Money price, boolean available) {

    public record Money(String amount, String currency) {
    }
}
