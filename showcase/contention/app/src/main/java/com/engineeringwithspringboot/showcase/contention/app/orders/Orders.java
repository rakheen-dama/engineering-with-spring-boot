package com.engineeringwithspringboot.showcase.contention.app.orders;

import static com.engineeringwithspringboot.showcase.contention.app.support.Sql.at;

import com.engineeringwithspringboot.showcase.contention.app.FrontrowProperties;
import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import com.engineeringwithspringboot.showcase.contention.app.limits.CustomerLimit;
import com.engineeringwithspringboot.showcase.contention.app.seats.BestAvailableTurns;
import com.engineeringwithspringboot.showcase.contention.app.seats.Seats;
import com.engineeringwithspringboot.showcase.contention.app.standing.StandingPool;
import com.engineeringwithspringboot.showcase.contention.app.support.Busy;
import com.engineeringwithspringboot.showcase.contention.app.support.DatabaseClock;
import com.engineeringwithspringboot.showcase.contention.app.support.Fact;
import com.engineeringwithspringboot.showcase.contention.app.support.InvalidInput;
import com.engineeringwithspringboot.showcase.contention.app.support.LockOrder;
import com.engineeringwithspringboot.showcase.contention.app.support.NotFound;
import com.engineeringwithspringboot.showcase.contention.app.support.Refused;
import com.engineeringwithspringboot.showcase.contention.app.support.Transactions;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * An order is one checkout: hold, then pay or give up. Each step is one transaction, so it happened or it didn't,
 * whenever the process dies. The steps take their locks in the one order of {@link LockOrder}.
 */
@Service
public class Orders {

    private static final Logger log = LoggerFactory.getLogger(Orders.class);

    /** A hold past its deadline reads 'expired' at once, whether or not the sweeper has been by. */
    private static final String SELECT = """
            SELECT o.id, o.event_id, e.name AS event_name, o.buyer,
                   CASE WHEN o.status = 'held' AND o.expires_at <= clock_timestamp() THEN 'expired' ELSE o.status END AS status,
                   o.expires_at, o.seat_labels, o.standing_quantity, o.created_at, o.finished_at,
                   clock_timestamp() AS server_time
            FROM orders o JOIN events e ON e.id = o.event_id
            """;

    /** The order after the step, and what the step did behind the scenes. */
    public record Result(Order order, List<Fact> facts) {
    }

    private record Locked(String status, Instant expiresAt, int seats, int standing) {
    }

    private record Owner(long eventId, String buyer) {
    }

    private final JdbcClient jdbc;
    private final Transactions transactions;
    private final DatabaseClock clock;
    private final Events events;
    private final CustomerLimit limit;
    private final Seats seats;
    private final BestAvailableTurns turns;
    private final StandingPool standing;
    private final FrontrowProperties properties;
    private final MeterRegistry meters;

    Orders(JdbcClient jdbc, Transactions transactions, DatabaseClock clock, Events events, CustomerLimit limit,
           Seats seats, BestAvailableTurns turns, StandingPool standing, FrontrowProperties properties, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
        this.events = events;
        this.limit = limit;
        this.seats = seats;
        this.turns = turns;
        this.standing = standing;
        this.properties = properties;
        this.meters = meters;
    }

    /** Holds everything the buyer asked for until the deadline, or nothing. */
    public Result hold(long eventId, HoldRequest request) {
        check(request);
        var facts = new ArrayList<Fact>();
        try {
            Supplier<Transactions.Done<UUID>> hold = () -> transactions.run(() -> {
                facts.clear();
                return hold(eventId, request, facts);
            });
            var done = request.bestAvailable() > 0 ? turns.take(hold) : hold.get();
            facts.add(retries(done.retries()));
            var order = find(done.value());
            log.info("hold taken: order {}, event {}, seats {}, standing {}, until {}", order.id(), eventId,
                    order.seats(), order.standing(), order.expiresAt());
            count("held");
            return new Result(order, facts);
        } catch (Refused refused) {
            log.info("hold refused: event {}, {}: {}", eventId, refused.code().key(), refused.getMessage());
            count(refused.code().key());
            throw refused;
        } catch (Busy busy) {
            count("busy");
            throw busy;
        }
    }

    private UUID hold(long eventId, HoldRequest request, List<Fact> facts) {
        var offer = events.offer(eventId);
        if (request.seating() && offer.seatRows() == 0) {
            throw new InvalidInput(request.seats().isEmpty() ? "bestAvailable" : "seats", "this event has no seats");
        }
        if (request.standing() > 0 && offer.tierId() == null) {
            throw new InvalidInput("standing", "this event has no standing tier");
        }

        limit.lock(eventId, request.buyer());
        var count = limit.require(eventId, request.buyer(), request.tickets(), clock.read());

        var choice = !request.seats().isEmpty() ? seats.named(eventId, request.seats())
                : request.bestAvailable() > 0 ? seats.bestAvailable(eventId, request.bestAvailable())
                : Seats.Choice.NONE;
        facts.addAll(choice.facts());

        var until = clock.read().plus(properties.holdTtl());      // after the waiting: the buyer gets the full time
        var order = jdbc.sql("""
                INSERT INTO orders (event_id, buyer, status, expires_at, seat_labels, standing_quantity)
                VALUES (:event, :buyer, 'held', :until, string_to_array(:labels, ','), :standing) RETURNING id""")
                .param("event", eventId).param("buyer", request.buyer()).param("until", at(until))
                .param("labels", String.join(",", choice.labels())).param("standing", request.standing())
                .query(UUID.class).single();
        if (!choice.seats().isEmpty()) {
            facts.add(seats.claim(choice.seats(), order, until));
        }
        if (request.standing() > 0) {
            facts.add(standing.take(offer.tierId(), request.standing(), order));
        }
        facts.add(count.fact());
        return order;
    }

    /**
     * Sells what the order holds, all of it, in one transaction: seats, ledger, tickets and the order itself. Paying
     * again answers with the same tickets, so a client that didn't hear the first answer can simply ask again.
     * The payment itself is a demo step: there is no card processor (README, known limits).
     */
    public Result pay(UUID id, String buyer) {
        var facts = new ArrayList<Fact>();
        var done = transactions.run(() -> {
            facts.clear();
            return pay(id, buyer, facts);
        });
        facts.add(retries(done.retries()));
        var order = find(id);
        if (done.value()) {
            log.info("order paid: {}, event {}, {} tickets", id, order.eventId(), order.tickets().size());
        }
        return new Result(order, facts);
    }

    /** Returns whether this call sold anything (false: it was paid already). */
    private boolean pay(UUID id, String buyer, List<Fact> facts) {
        long eventId = requireOwner(id, buyer);
        limit.lock(eventId, buyer);
        var order = lock(id);
        switch (order.status()) {
            case "paid" -> {
                facts.add(new Fact("replay", "already paid: the same tickets, nothing written"));
                return false;
            }
            case "released" -> throw new Refused(Refused.Code.HOLD_RELEASED, "This hold was released");
            default -> {
            }
        }
        seats.lockOf(id);
        var tier = order.standing() > 0 ? events.offer(eventId).tierId() : null;
        if (tier != null) {
            standing.lock(tier);
        }

        var now = clock.read();                                   // only now: see LockOrder, "The clock is read last"
        if (!order.status().equals("held") || !order.expiresAt().isAfter(now)
                || seats.sell(id, now) != order.seats()) {
            throw expired(order, now);
        }
        if (tier != null) {
            standing.sell(tier, order.standing());
        }
        jdbc.sql("""
                INSERT INTO tickets (order_id, event_id, seat_id)
                SELECT :order, :event, s.id FROM seats s WHERE s.order_id = :order
                UNION ALL SELECT :order, :event, NULL FROM generate_series(1, :standing)""")
                .param("order", id).param("event", eventId).param("standing", order.standing()).update();
        jdbc.sql("UPDATE orders SET status = 'paid', finished_at = clock_timestamp() WHERE id = :id").param("id", id).update();
        facts.add(new Fact("sale", "one transaction: %d seats sold, %d standing off the ledger, %d tickets issued"
                .formatted(order.seats(), order.standing(), order.seats() + order.standing())));
        return true;
    }

    /** Gives everything back at once. A hold that is over already stays as it is. */
    public Result release(UUID id, String buyer) {
        var done = transactions.run(() -> {
            long eventId = requireOwner(id, buyer);
            limit.lock(eventId, buyer);
            var order = lock(id);
            if (order.status().equals("paid")) {
                throw new Refused(Refused.Code.ALREADY_PAID, "This order is paid already");
            }
            if (!order.status().equals("held")) {
                return false;
            }
            seats.lockOf(id);
            seats.free(id);
            jdbc.sql("UPDATE orders SET status = 'released', finished_at = clock_timestamp() WHERE id = :id")
                    .param("id", id).update();
            return true;
        });
        var order = find(id);
        if (done.value()) {
            log.info("hold released: order {}, event {}", id, order.eventId());
        }
        return new Result(order, List.of(retries(done.retries())));
    }

    public Order get(UUID id, String buyer) {
        requireOwner(id, buyer);
        return find(id);
    }

    /**
     * A buyer's orders, newest first, a page at a time.
     *
     * @param paidOnly leave out checkouts that are open or came to nothing
     * @param before   the last order of the page before, or null for the newest
     */
    public List<Order> of(String buyer, boolean paidOnly, UUID before, int limit) {
        var query = jdbc.sql(SELECT + "WHERE o.buyer = :buyer"
                        + (paidOnly ? " AND o.status = 'paid'" : "")
                        + (before != null ? " AND o.id < :before" : "")
                        + " ORDER BY o.id DESC LIMIT :limit")
                .param("buyer", buyer).param("limit", limit);
        return load(before == null ? query : query.param("before", before));
    }

    /** The buyer's checkouts in progress for one event, oldest deadline first. */
    public List<Order> open(long eventId, String buyer) {
        return load(jdbc.sql(SELECT + """
                WHERE o.event_id = :event AND o.buyer = :buyer AND o.status = 'held' AND o.expires_at > now()
                ORDER BY o.expires_at""")
                .param("event", eventId).param("buyer", buyer));
    }

    private Order find(UUID id) {
        return load(jdbc.sql(SELECT + "WHERE o.id = :id").param("id", id)).getFirst();
    }

    /** The orders, then all their tickets in one go. */
    private List<Order> load(JdbcClient.StatementSpec query) {
        var orders = query.query((rs, n) -> order(rs)).list();
        var paid = orders.stream().filter(o -> o.status().equals("paid")).map(Order::id).toList();
        if (paid.isEmpty()) {
            return orders;
        }
        record Row(UUID orderId, UUID id, String seat) {
        }
        var tickets = jdbc.sql("""
                SELECT t.order_id, t.id, s.row_label || s.seat_number AS seat
                FROM tickets t LEFT JOIN seats s ON s.id = t.seat_id
                WHERE t.order_id IN (:orders) ORDER BY s.row_index, s.seat_number, t.id""")
                .param("orders", paid).query(Row.class).list().stream()
                .collect(Collectors.groupingBy(Row::orderId,
                        Collectors.mapping(row -> new Order.Ticket(row.id(), row.seat()), Collectors.toList())));
        return orders.stream().map(o -> o.with(tickets.getOrDefault(o.id(), List.of()))).toList();
    }

    private static Order order(ResultSet rs) throws SQLException {
        return new Order(rs.getObject("id", UUID.class), rs.getLong("event_id"), rs.getString("event_name"),
                rs.getString("buyer"), rs.getString("status"), instant(rs, "expires_at"),
                List.of((String[]) rs.getArray("seat_labels").getArray()), rs.getInt("standing_quantity"), List.of(),
                instant(rs, "created_at"), instant(rs, "finished_at"), instant(rs, "server_time"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }

    private static void check(HoldRequest request) {
        if (!request.seats().isEmpty() && request.bestAvailable() > 0) {
            throw new InvalidInput("bestAvailable", "name the seats or ask for the best available, not both");
        }
        if (request.tickets() == 0) {
            throw new InvalidInput("seats", "ask for at least one seat or standing ticket");
        }
    }

    private long requireOwner(UUID id, String buyer) {
        var owner = jdbc.sql("SELECT event_id, buyer FROM orders WHERE id = :id").param("id", id)
                .query(Owner.class).optional().orElseThrow(() -> new NotFound("no order " + id));
        if (!owner.buyer().equals(buyer)) {
            throw new Refused(Refused.Code.NOT_YOURS, "This order belongs to someone else");
        }
        return owner.eventId();
    }

    private Locked lock(UUID id) {
        return jdbc.sql("""
                SELECT status, expires_at, cardinality(seat_labels) AS seats, standing_quantity AS standing
                FROM orders WHERE id = :id FOR UPDATE""").param("id", id).query(Locked.class).single();
    }

    private static Refused expired(Locked order, Instant now) {
        return new Refused(Refused.Code.HOLD_EXPIRED, "Your hold has expired, and what it held is back on sale")
                .with("expiresAt", order.expiresAt())
                .because(new Fact("hold", "the deadline had passed on the database's clock; nothing was written"));
    }

    private static Fact retries(int retries) {
        return new Fact("retries", "transaction retried %d×".formatted(retries));
    }

    private void count(String outcome) {
        meters.counter("frontrow.holds", "outcome", outcome).increment();
    }
}
