package com.engineeringwithspringboot.apidesign.booking;

import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** ❌ POST is not idempotent and nothing makes it so: a retry after a lost reply books a second time. */
@Component("no-key")
class NoKey implements BookingIntake {

    private final Bookings bookings;
    private final BookingObserver observer;

    NoKey(Bookings bookings, BookingObserver observer) {
        this.bookings = bookings;
        this.observer = observer;
    }

    @Override
    public ResponseEntity<Booking> book(String user, long eventId, BookingRequest request, String idempotencyKey) {
        var booking = bookings.book(user, eventId, request);
        observer.committed(booking);
        return ResponseEntity.created(URI.create("/bookings/" + booking.id())).body(booking);
    }
}
