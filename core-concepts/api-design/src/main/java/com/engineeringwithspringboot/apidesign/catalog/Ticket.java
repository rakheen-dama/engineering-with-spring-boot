package com.engineeringwithspringboot.apidesign.catalog;

import java.math.BigDecimal;

public record Ticket(long id, long eventId, String section, String seat, BigDecimal price, boolean available) {
}
