package com.engineeringwithspringboot.apidesign.booking;

import java.math.BigDecimal;

public record Booking(long id, long eventId, String user, String section, int quantity, BigDecimal total,
                      String status) {
}
