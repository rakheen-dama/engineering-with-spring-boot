package com.engineeringwithspringboot.showcase.contention.app.seats;

import static com.engineeringwithspringboot.showcase.contention.app.support.Sql.at;

import com.engineeringwithspringboot.showcase.contention.app.support.Fact;
import com.engineeringwithspringboot.showcase.contention.app.support.InvalidInput;
import com.engineeringwithspringboot.showcase.contention.app.support.LockOrder;
import com.engineeringwithspringboot.showcase.contention.app.support.Refused;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Taking seats. The seat row is the source of truth; a hold is two columns on it ({@code order_id},
 * {@code reserved_until}) and runs out by itself, in the WHERE clause. Every method runs in the caller's transaction,
 * and every lock on more than one seat is taken in seat order ({@link LockOrder}).
 */
@Component
public class Seats {

    private static final String FREE =
            "status = 'available' AND (reserved_until IS NULL OR reserved_until <= clock_timestamp())";
    private static final String SEAT = "id, row_index, row_label AS row, seat_number AS number, " + FREE + " AS free";
    private static final String IN_SEAT_ORDER = " ORDER BY row_index, seat_number ";

    /** The seats a hold is about to claim, and what was done to find them. */
    public record Choice(List<Seat> seats, List<Fact> facts) {

        public static final Choice NONE = new Choice(List.of(), List.of());

        public List<String> labels() {
            return seats.stream().map(Seat::label).toList();
        }
    }

    private final JdbcClient jdbc;

    Seats(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The seats the buyer named. Several are locked first, in seat order, and refused together if any of them is
     * gone. A single seat needs no lock of its own: the conditional write in {@link #claim} is enough.
     */
    public Choice named(long eventId, List<String> labels) {
        var seats = find(eventId, labels);
        if (seats.size() == 1) {
            return new Choice(seats, List.of());
        }
        var locked = jdbc.sql("SELECT " + SEAT + " FROM seats WHERE id IN (:ids)" + IN_SEAT_ORDER + "FOR UPDATE")
                .param("ids", ids(seats)).query(Seat.class).list();
        var gone = locked.stream().filter(seat -> !seat.free()).toList();
        if (!gone.isEmpty()) {
            throw taken(gone, "locked %d seats in seat order; not free: ".formatted(locked.size()));
        }
        return new Choice(locked, List.of(
                new Fact("seat-locks", "locked %d seats in seat order; all free".formatted(locked.size()))));
    }

    /**
     * The first {@code together} adjacent seats from the front. "Adjacent" is decided in Java, between a read and a
     * write, so the event's open seats stay locked in between; requests like this one take turns (lesson episode 4).
     */
    public Choice bestAvailable(long eventId, int together) {
        long started = System.nanoTime();
        var open = jdbc.sql("SELECT " + SEAT + " FROM seats WHERE event_id = :event AND " + FREE + IN_SEAT_ORDER
                        + "FOR UPDATE")
                .param("event", eventId).query(Seat.class).list();
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        var locks = new Fact("seat-locks", "locked %d open seats in seat order to choose %d together; waited %d ms for the locks"
                .formatted(open.size(), together, millis));
        var block = AdjacentSeats.findFirst(open, together);
        if (block.isEmpty()) {
            throw new Refused(Refused.Code.SOLD_OUT, together == 1 ? "No seat is free"
                    : "No %d seats together are free".formatted(together)).because(locks);
        }
        return new Choice(block, List.of(locks));
    }

    /**
     * The conditional write: the seats become this order's if they are still free. Fewer rows than seats means that
     * somebody else was first; the refusal rolls everything back.
     */
    public Fact claim(List<Seat> seats, UUID order, Instant until) {
        int changed = jdbc.sql("UPDATE seats SET order_id = :order, reserved_until = :until WHERE id IN (:ids) AND " + FREE)
                .param("order", order).param("until", at(until)).param("ids", ids(seats)).update();
        if (changed < seats.size()) {
            throw taken(seats, "conditional write: %d rows changed; ".formatted(changed));
        }
        return new Fact("conditional-write", "conditional write: %d %s changed".formatted(changed, changed == 1 ? "row" : "rows"));
    }

    /** Locks the seats that (still) belong to an order, in seat order. */
    public void lockOf(UUID order) {
        jdbc.sql("SELECT id FROM seats WHERE order_id = :order" + IN_SEAT_ORDER + "FOR UPDATE")
                .param("order", order).query(Long.class).list();
    }

    /** Sells the order's seats whose hold hasn't run out at {@code now}; returns how many that were. */
    public int sell(UUID order, Instant now) {
        return jdbc.sql("""
                UPDATE seats SET status = 'sold', reserved_until = NULL
                WHERE order_id = :order AND status = 'available' AND reserved_until > :now""")
                .param("order", order).param("now", at(now)).update();
    }

    public void free(UUID order) {
        jdbc.sql("UPDATE seats SET order_id = NULL, reserved_until = NULL WHERE order_id = :order AND status = 'available'")
                .param("order", order).update();
    }

    private List<Seat> find(long eventId, List<String> labels) {
        var wanted = new HashSet<String>();
        for (var label : labels) {
            if (!wanted.add(label)) {
                throw new InvalidInput("seats", label + " is listed twice");
            }
        }
        var found = jdbc.sql("SELECT " + SEAT + " FROM seats WHERE event_id = :event AND (row_label, seat_number) IN (:labels)")
                .param("event", eventId)
                .param("labels", labels.stream().map(SeatLabel::parse).map(l -> new Object[] {l.row(), l.number()}).toList())
                .query(Seat.class).list();
        found.forEach(seat -> wanted.remove(seat.label()));
        if (!wanted.isEmpty()) {
            throw new InvalidInput("seats", "this event has no seat " + String.join(", ", wanted.stream().sorted().toList()));
        }
        return found;
    }

    private Refused taken(List<Seat> candidates, String how) {
        record Gone(String label, String status) {
        }
        var gone = jdbc.sql("SELECT row_label || seat_number AS label, status FROM seats WHERE id IN (:ids) AND NOT ("
                        + FREE + ")" + IN_SEAT_ORDER)
                .param("ids", ids(candidates)).query(Gone.class).list();
        var labels = gone.stream().map(Gone::label).toList();
        var why = gone.stream().map(g -> g.label() + (g.status().equals("sold") ? " is sold" : " is held")).toList();
        var detail = labels.isEmpty() ? "The seat was just taken"
                : String.join(", ", labels) + (labels.size() == 1 ? " was just taken" : " were just taken");
        return new Refused(Refused.Code.SEAT_TAKEN, detail).with("seats", labels)
                .because(new Fact("conditional-write", how + String.join(", ", why)));
    }

    private static List<Long> ids(List<Seat> seats) {
        return seats.stream().map(Seat::id).toList();
    }
}
