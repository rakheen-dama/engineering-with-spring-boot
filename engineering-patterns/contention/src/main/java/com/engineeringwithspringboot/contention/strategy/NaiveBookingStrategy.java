package com.engineeringwithspringboot.contention.strategy;

import com.engineeringwithspringboot.contention.Booking;
import com.engineeringwithspringboot.contention.BookingRepository;
import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingStrategy;
import com.engineeringwithspringboot.contention.EventNotFoundException;
import com.engineeringwithspringboot.contention.EventRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The version almost everyone writes first. It is transactional, it checks for
 * sold-out, and it looks correct in a code review.
 *
 * <p>It is broken. Under PostgreSQL's default READ COMMITTED isolation, two
 * transactions can both read {@code availableSeats = 1}, both pass the check, and
 * both write {@code availableSeats = 0}. Two bookings are inserted, one seat is
 * decremented. That is a <em>lost update</em>, and it oversells the event.
 */
@Component("naive")
public class NaiveBookingStrategy implements BookingStrategy {

    private final EventRepository events;
    private final BookingRepository bookings;

    public NaiveBookingStrategy(EventRepository events, BookingRepository bookings) {
        this.events = events;
        this.bookings = bookings;
    }

    @Override
    @Transactional
    public BookingResult book(long eventId, String userId) {
        var event = events.findById(eventId)                       // 1. read
                .orElseThrow(() -> new EventNotFoundException(eventId));

        if (event.getAvailableSeats() <= 0) {                      // 2. check
            return BookingResult.soldOut();
        }

        event.setAvailableSeats(event.getAvailableSeats() - 1);    // 3. write (flushed on commit)
        var booking = bookings.save(new Booking(eventId, userId));
        return BookingResult.booked(booking.getId());
    }
}
