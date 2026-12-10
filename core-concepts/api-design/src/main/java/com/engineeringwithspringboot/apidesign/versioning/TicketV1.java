package com.engineeringwithspringboot.apidesign.versioning;

import java.math.BigDecimal;

/** Version 1 of a ticket: {@code "price": 45.00}, a bare number in an unstated currency. */
public record TicketV1(long id, long eventId, String section, String seat, BigDecimal price, boolean available) {
}
