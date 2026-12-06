package com.engineeringwithspringboot.contention.holds;

import com.engineeringwithspringboot.contention.support.BookingSql;
import com.engineeringwithspringboot.contention.support.FailureInjector;
import com.engineeringwithspringboot.contention.support.FailurePoint;
import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 7, option B: the lease is a Redis key, {@code SET seat-hold:<id> <user> NX PX <ttl>}.
 *
 * <p>Fast, and Redis expires it for us. Holding works fine.
 *
 * <p><b>Confirming is broken on purpose.</b> It needs two writes in two different
 * stores - delete the Redis hold, mark the seat sold in Postgres - and no single
 * transaction covers both. Crash between them and the stores disagree:
 * <ul>
 *   <li>This order (Redis first): the hold is gone but the seat isn't sold, so
 *       someone else can grab a seat the first buyer was paying for.</li>
 *   <li>Other order (Postgres first): the seat is sold but still looks held until the
 *       key expires. Swapping the order only swaps which failure you get.</li>
 * </ul>
 * This is the problem that pushed Shopify to move reservations into the same
 * database as the inventory ledger - the capstone episode.
 *
 * <p>(The GET-then-DEL below is also not atomic; a Lua script would fix that,
 * but not the two-store problem.)
 */
@Component("lease-redis")
public class RedisLeaseStrategy implements SeatHoldStrategy {

    private final StringRedisTemplate redis;
    private final JdbcClient jdbc;
    private final BookingSql bookings;
    private final FailureInjector failures;
    private final TransactionTemplate transaction;

    RedisLeaseStrategy(StringRedisTemplate redis, JdbcClient jdbc, BookingSql bookings,
                       FailureInjector failures, PlatformTransactionManager transactionManager) {
        this.redis = redis;
        this.jdbc = jdbc;
        this.bookings = bookings;
        this.failures = failures;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public boolean hold(long seatId, String userId, Duration ttl) {
        if (!seatIsAvailable(seatId)) {
            return false;
        }
        Boolean acquired = redis.opsForValue().setIfAbsent(key(seatId), userId, ttl);
        return Boolean.TRUE.equals(acquired) || userId.equals(redis.opsForValue().get(key(seatId)));
    }

    @Override
    public boolean confirm(long seatId, String userId) {
        if (!userId.equals(redis.opsForValue().get(key(seatId)))) {
            return false;
        }

        redis.delete(key(seatId));                                  // write 1: Redis

        failures.maybeCrash(FailurePoint.CONFIRM_BETWEEN_WRITES);   // a crash here leaves the stores disagreeing

        return Boolean.TRUE.equals(transaction.execute(status -> {  // write 2: Postgres
            var eventId = jdbc.sql("""
                            update seats set status = 'sold', user_id = :userId
                            where id = :seatId and status = 'available'
                            returning event_id
                            """)
                    .param("userId", userId)
                    .param("seatId", seatId)
                    .query(Long.class)
                    .optional();
            if (eventId.isEmpty()) {
                return false;
            }
            bookings.takeFromCounter(eventId.get(), 1);
            bookings.insertSeatBooking(eventId.get(), seatId, userId);
            return true;
        }));
    }

    private boolean seatIsAvailable(long seatId) {
        return jdbc.sql("select count(*) from seats where id = :seatId and status = 'available'")
                .param("seatId", seatId)
                .query(Long.class)
                .single() == 1;
    }

    private static String key(long seatId) {
        return "seat-hold:" + seatId;
    }
}
