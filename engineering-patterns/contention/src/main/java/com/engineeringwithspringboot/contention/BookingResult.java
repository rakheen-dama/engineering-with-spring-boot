package com.engineeringwithspringboot.contention;

/** Outcome of a booking attempt. Sealed so callers must handle every case. */
public sealed interface BookingResult {

    record Booked(long bookingId) implements BookingResult {
    }

    record SoldOut() implements BookingResult {
    }

    /** Episode 6: the customer already holds the maximum number of tickets. */
    record LimitReached() implements BookingResult {
    }

    static BookingResult booked(long bookingId) {
        return new Booked(bookingId);
    }

    static BookingResult soldOut() {
        return new SoldOut();
    }

    static BookingResult limitReached() {
        return new LimitReached();
    }
}
