package com.engineeringwithspringboot.contention.limits;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingStrategy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Episode 6, broken on purpose: the limit check under PostgreSQL's default
 * READ COMMITTED. The seat counter is safe (conditional write); the per-customer
 * limit is not - concurrent requests from one customer all see the old count.
 */
@Component("limit-naive")
public class LimitNaiveStrategy implements BookingStrategy {

    private final LimitCheckedBooking booking;

    LimitNaiveStrategy(LimitCheckedBooking booking) {
        this.booking = booking;
    }

    @Override
    @Transactional
    public BookingResult book(long eventId, String userId) {
        return booking.run(eventId, userId);
    }
}
