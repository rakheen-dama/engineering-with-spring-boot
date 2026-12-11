package com.engineeringwithspringboot.contention.limits;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingStrategy;
import com.engineeringwithspringboot.contention.support.TransactionRetrier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;

/**
 * Episode 6, fix A: same code, SERIALIZABLE isolation.
 *
 * <p>PostgreSQL tracks what each transaction read. If two transactions' reads and
 * writes can't be put in any one-at-a-time order, one of them fails at commit with
 * SQLSTATE 40001 and we retry it; on the retry it sees the other's booking.
 *
 * <p>Cost: conflict tracking on every transaction, and thrown-away work on every abort.
 */
@Component("limit-serializable")
public class LimitSerializableStrategy implements BookingStrategy {

    static final int MAX_ATTEMPTS = 50;

    private final LimitCheckedBooking booking;
    private final TransactionRetrier retrier;

    LimitSerializableStrategy(LimitCheckedBooking booking, TransactionRetrier retrier) {
        this.booking = booking;
        this.retrier = retrier;
    }

    @Override
    public BookingResult book(long eventId, String userId) {
        return retrier.execute("limit-serializable", TransactionDefinition.ISOLATION_SERIALIZABLE, MAX_ATTEMPTS,
                () -> booking.run(eventId, userId));
    }
}
