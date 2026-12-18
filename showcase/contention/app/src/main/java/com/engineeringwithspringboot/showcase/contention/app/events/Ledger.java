package com.engineeringwithspringboot.showcase.contention.app.events;

import com.engineeringwithspringboot.showcase.contention.app.limits.CustomerLimit;
import com.engineeringwithspringboot.showcase.contention.app.standing.StandingPool;
import com.engineeringwithspringboot.showcase.contention.app.support.DatabaseClock;
import com.engineeringwithspringboot.showcase.contention.app.support.NotFound;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The books of one event, counted row by row, and whether they add up. One statement, so one moment in time. */
@Component
public class Ledger {

    public record SeatBooks(int total, int available, int held, int sold, int tickets, int soldTwice) {
    }

    public record StandingBooks(int stock, int onHand, int held, int tickets, int pool, int poolCap) {
    }

    /** @param heldOrders checkouts in progress */
    public record OrderBooks(int heldOrders, int paidOrders, int tickets) {
    }

    /** One buyer's tickets for the event, paid or in a live hold. */
    public record BuyerBooks(String buyer, int paid, int held, int limit) {
    }

    /** @param problems empty when the books add up */
    public record Stats(long eventId, SeatBooks seats, StandingBooks standing, OrderBooks orders, BuyerBooks buyer,
                        boolean ok, List<String> problems) {
    }

    private record Row(int seats, int seatsAvailable, int seatsHeld, int seatsSold, int seatTickets, int soldTwice,
                       int stock, int onHand, int standingHeld, int standingTickets, int pool, int heldOrders,
                       int paidOrders) {
    }

    private final JdbcClient jdbc;
    private final StandingPool pool;
    private final CustomerLimit limit;
    private final DatabaseClock clock;

    Ledger(JdbcClient jdbc, StandingPool pool, CustomerLimit limit, DatabaseClock clock) {
        this.jdbc = jdbc;
        this.pool = pool;
        this.limit = limit;
        this.clock = clock;
    }

    /** @param buyer whose own count to add, or null */
    public Stats stats(long eventId, String buyer) {
        var r = jdbc.sql("""
                WITH s AS (SELECT count(*) AS total,
                                  count(*) FILTER (WHERE status = 'sold') AS sold,
                                  count(*) FILTER (WHERE status = 'available' AND reserved_until > now()) AS held
                           FROM seats WHERE event_id = :event),
                     t AS (SELECT count(*) AS total, count(seat_id) AS seated, count(DISTINCT seat_id) AS seats
                           FROM tickets WHERE event_id = :event),
                     o AS (SELECT count(*) FILTER (WHERE status = 'paid') AS paid,
                                  count(*) FILTER (WHERE status = 'held' AND expires_at > now()) AS held,
                                  coalesce(sum(standing_quantity) FILTER (WHERE status = 'held' AND expires_at > now()), 0) AS standing
                           FROM orders WHERE event_id = :event)
                SELECT s.total::int AS seats, (s.total - s.sold - s.held)::int AS seats_available, s.held::int AS seats_held,
                       s.sold::int AS seats_sold, t.seated::int AS seat_tickets, (t.seated - t.seats)::int AS sold_twice,
                       coalesce(tier.stock, 0) AS stock, coalesce(tier.on_hand, 0) AS on_hand,
                       o.standing::int AS standing_held, (t.total - t.seated)::int AS standing_tickets,
                       (SELECT count(*) FROM reservation_units WHERE tier_id = tier.id)::int AS pool,
                       o.held::int AS held_orders, o.paid::int AS paid_orders
                FROM events e CROSS JOIN s CROSS JOIN t CROSS JOIN o LEFT JOIN standing_tiers tier ON tier.event_id = e.id
                WHERE e.id = :event""")
                .param("event", eventId).query(Row.class).optional()
                .orElseThrow(() -> new NotFound("no event " + eventId));
        BuyerBooks theirs = null;
        if (buyer != null) {
            var count = limit.count(eventId, buyer, clock.read());
            theirs = new BuyerBooks(buyer, count.paid(), count.held(), CustomerLimit.MAX);
        }
        var problems = problems(r);
        return new Stats(eventId,
                new SeatBooks(r.seats, r.seatsAvailable, r.seatsHeld, r.seatsSold, r.seatTickets, r.soldTwice),
                new StandingBooks(r.stock, r.onHand, r.standingHeld, r.standingTickets, r.pool, pool.cap()),
                new OrderBooks(r.heldOrders, r.paidOrders, r.seatTickets + r.standingTickets),
                theirs, problems.isEmpty(), problems);
    }

    private List<String> problems(Row r) {
        var problems = new ArrayList<String>();
        if (r.soldTwice > 0) {
            problems.add(r.soldTwice + " seats have more than one ticket");
        }
        if (r.seatsSold != r.seatTickets) {
            problems.add("%d seats sold but %d seat tickets".formatted(r.seatsSold, r.seatTickets));
        }
        if (r.onHand + r.standingTickets != r.stock) {
            problems.add("%d standing on hand and %d tickets don't make %d".formatted(r.onHand, r.standingTickets, r.stock));
        }
        if (r.pool + r.standingHeld > r.onHand) {
            problems.add("%d in the pool and %d held, but only %d on hand".formatted(r.pool, r.standingHeld, r.onHand));
        }
        if (r.pool > pool.cap()) {
            problems.add("%d rows in a pool capped at %d".formatted(r.pool, pool.cap()));
        }
        return problems;
    }
}
