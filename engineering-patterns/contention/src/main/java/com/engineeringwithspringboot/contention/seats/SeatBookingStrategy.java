package com.engineeringwithspringboot.contention.seats;

import com.engineeringwithspringboot.contention.BookingResult;

/**
 * Episode 3: book one specific seat. Bean name = strategy key.
 * {@link BookingResult.SoldOut} here means "that seat is taken".
 */
public interface SeatBookingStrategy {

    BookingResult book(long eventId, String seatLabel, String userId);
}
