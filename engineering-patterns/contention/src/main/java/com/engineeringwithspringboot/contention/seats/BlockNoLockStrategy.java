package com.engineeringwithspringboot.contention.seats;

import com.engineeringwithspringboot.contention.support.BookingSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Episode 4, broken on purpose: read the seat map, pick a block, write.
 * Two groups read the same map, pick the same four seats, and both "win".
 */
@Component("block-no-lock")
public class BlockNoLockStrategy implements BlockBookingStrategy {

    private final JdbcClient jdbc;
    private final BookingSql bookings;
    private final BlockSeller seller;

    BlockNoLockStrategy(JdbcClient jdbc, BookingSql bookings, BlockSeller seller) {
        this.jdbc = jdbc;
        this.bookings = bookings;
        this.seller = seller;
    }

    @Override
    @Transactional
    public BlockResult bookBlock(long eventId, int size, String userId) {
        bookings.requireEvent(eventId);
        var open = jdbc.sql("""
                        select id, row_label, seat_number from seats
                        where event_id = :eventId and status = 'available'
                        order by row_label, seat_number
                        """)
                .param("eventId", eventId)
                .query(SeatRef.MAPPER)
                .list();

        var block = AdjacentSeats.findFirst(open, size);
        if (block.isEmpty()) {
            return new BlockResult.NoBlockAvailable();
        }
        return seller.sell(eventId, block, userId);   // the map may have changed since we read it
    }
}
