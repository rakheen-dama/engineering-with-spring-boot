package com.engineeringwithspringboot.contention.seats;

import com.engineeringwithspringboot.contention.support.BookingSql;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Marks the chosen seats sold and records the bookings. Deliberately has no
 * "is it still available?" guard: whether that's safe depends entirely on what
 * the calling strategy did before (locked the rows, or didn't).
 */
@Component
class BlockSeller {

    private final JdbcClient jdbc;
    private final BookingSql bookings;

    BlockSeller(JdbcClient jdbc, BookingSql bookings) {
        this.jdbc = jdbc;
        this.bookings = bookings;
    }

    BlockResult sell(long eventId, List<SeatRef> block, String userId) {
        jdbc.sql("update seats set status = 'sold', user_id = :userId where id in (:seatIds)")
                .param("userId", userId)
                .param("seatIds", block.stream().map(SeatRef::id).toList())
                .update();
        bookings.takeFromCounter(eventId, block.size());
        for (var seat : block) {
            bookings.insertSeatBooking(eventId, seat.id(), userId);
        }
        return new BlockResult.Booked(block.stream().map(SeatRef::label).toList());
    }
}
