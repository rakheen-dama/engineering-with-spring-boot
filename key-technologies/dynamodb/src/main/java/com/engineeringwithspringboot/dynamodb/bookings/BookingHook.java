package com.engineeringwithspringboot.dynamodb.bookings;

/**
 * Test seam: called after the seat is taken and before the booking is recorded. Does nothing in the app;
 * the tests make it throw, as if the process died there.
 */
public interface BookingHook {

    BookingHook NONE = (eventId, buyerId) -> {
    };

    void afterSeat(String eventId, String buyerId);
}
