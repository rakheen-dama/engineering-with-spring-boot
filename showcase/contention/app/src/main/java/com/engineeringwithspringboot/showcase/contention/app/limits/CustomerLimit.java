package com.engineeringwithspringboot.showcase.contention.app.limits;

import static com.engineeringwithspringboot.showcase.contention.app.support.Sql.at;

import com.engineeringwithspringboot.showcase.contention.app.support.Fact;
import com.engineeringwithspringboot.showcase.contention.app.support.Refused;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * At most {@value #MAX} tickets per customer and event, counted when tickets are held, so that nobody hoards seats in
 * twenty tabs. The rule spans rows (a new hold is a new row, so two tabs never touch the same one), and no row lock
 * notices that by itself: both would count 3 and both would add one (lesson episode 6). So every hold first locks
 * the customer's own row for the event, and only then counts. Counting it out of the orders, rather than keeping a
 * counter, is what lets a lapsed hold stop counting without anybody updating anything.
 */
@Component
public class CustomerLimit {

    public static final int MAX = 4;

    /** @param held tickets in live holds (checkouts whose deadline lies ahead) */
    public record Count(int paid, int held) {

        public int total() {
            return paid + held;
        }

        public Fact fact() {
            return new Fact("limit", "your limit: %d of %d (%d paid, %d on hold)".formatted(total(), MAX, paid, held));
        }
    }

    private final JdbcClient jdbc;

    CustomerLimit(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Waits until no other request of this customer is in the middle of one. The first lock of every path. */
    public void lock(long eventId, String buyer) {
        jdbc.sql("INSERT INTO customer_limits (event_id, buyer) VALUES (:event, :buyer) ON CONFLICT DO NOTHING")
                .param("event", eventId).param("buyer", buyer).update();
        jdbc.sql("SELECT 1 FROM customer_limits WHERE event_id = :event AND buyer = :buyer FOR UPDATE")
                .param("event", eventId).param("buyer", buyer).query(Integer.class).single();
    }

    /** Refuses if {@code asked} more would be too many. Only meaningful while holding {@link #lock}. */
    public Count require(long eventId, String buyer, int asked, Instant now) {
        var count = count(eventId, buyer, now);
        if (count.total() + asked > MAX) {
            throw new Refused(Refused.Code.LIMIT_REACHED,
                    asked > MAX ? "You asked for %d tickets; the most is %d per customer for this event".formatted(asked, MAX)
                            : "You have %d of %d tickets for this event".formatted(count.total(), MAX))
                    .with("has", count.total()).with("limit", MAX).with("asked", asked)
                    .because(count.fact());
        }
        return new Count(count.paid(), count.held() + asked);
    }

    public Count count(long eventId, String buyer, Instant now) {
        return jdbc.sql("""
                SELECT coalesce(sum(n) FILTER (WHERE status = 'paid'), 0)::int AS paid,
                       coalesce(sum(n) FILTER (WHERE status = 'held' AND expires_at > :now), 0)::int AS held
                FROM (SELECT status, expires_at, cardinality(seat_labels) + standing_quantity AS n
                      FROM orders WHERE event_id = :event AND buyer = :buyer) AS theirs""")
                .param("event", eventId).param("buyer", buyer).param("now", at(now)).query(Count.class).single();
    }
}
