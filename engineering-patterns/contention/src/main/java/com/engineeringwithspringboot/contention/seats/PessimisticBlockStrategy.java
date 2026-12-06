package com.engineeringwithspringboot.contention.seats;

import com.engineeringwithspringboot.contention.support.BookingSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Episode 4, fixed: lock what you read, decide while it's held still, write, commit.
 *
 * <pre>
 * SELECT ... FROM seats WHERE event_id = ? AND status = 'available'
 * ORDER BY row_label, seat_number
 * FOR UPDATE
 * </pre>
 *
 * A second group running the same query waits; by the time it gets the rows,
 * our seats are sold and drop out of its results.
 *
 * <ul>
 *   <li><b>Cost:</b> we lock every open seat for the event to sell four, so bookings
 *       for one event run one at a time. Keep the transaction short - never call a
 *       payment API while holding these locks.</li>
 *   <li><b>Deadlocks:</b> {@code ORDER BY} before {@code FOR UPDATE} makes every
 *       transaction lock rows in the same order, so no lock cycle can form.
 *       {@code DeadlockDemoTest} shows what happens without that.</li>
 * </ul>
 */
@Component("pessimistic")
public class PessimisticBlockStrategy implements BlockBookingStrategy {

    private final JdbcClient jdbc;
    private final BookingSql bookings;
    private final BlockSeller seller;

    PessimisticBlockStrategy(JdbcClient jdbc, BookingSql bookings, BlockSeller seller) {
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
                        for update
                        """)
                .param("eventId", eventId)
                .query(SeatRef.MAPPER)
                .list();

        var block = AdjacentSeats.findFirst(open, size);
        if (block.isEmpty()) {
            return new BlockResult.NoBlockAvailable();
        }
        return seller.sell(eventId, block, userId);
    }
}
