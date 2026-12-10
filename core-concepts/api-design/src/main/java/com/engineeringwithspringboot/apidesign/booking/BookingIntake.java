package com.engineeringwithspringboot.apidesign.booking;

import org.springframework.http.ResponseEntity;

/**
 * Episode 5: what {@code POST /events/{id}/bookings} does with a retry. Beans are named by {@code ?strategy=}.
 *
 * @param idempotencyKey the {@code Idempotency-Key} header, or null
 */
public interface BookingIntake {

    ResponseEntity<Booking> book(String user, long eventId, BookingRequest request, String idempotencyKey);
}
