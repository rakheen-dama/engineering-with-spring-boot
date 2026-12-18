package com.engineeringwithspringboot.showcase.contention.app.standing;

import static com.engineeringwithspringboot.showcase.contention.app.support.Sql.at;

import com.engineeringwithspringboot.showcase.contention.app.FrontrowProperties;
import com.engineeringwithspringboot.showcase.contention.app.support.DatabaseClock;
import com.engineeringwithspringboot.showcase.contention.app.support.Fact;
import com.engineeringwithspringboot.showcase.contention.app.support.Refused;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Standing tickets: interchangeable, so a rush needn't queue on one counter. The tier keeps a pool of rows, one per
 * ticket that can be taken now, and buyers take different ones with {@code FOR UPDATE SKIP LOCKED}, which passes over
 * a row somebody is taking instead of waiting for it (lesson episode 9). The pool is capped and refilled from the
 * ledger by whoever finds it dry, so 100,000 tickets don't mean 100,000 rows. Runs in the caller's transaction.
 *
 * <p>Every transaction keeps: {@code on_hand = rows in the pool + tickets in live holds + those not in the pool yet}.
 * A hold that lapses moves to the last group by itself, and the next refill finds it there.
 */
@Component
public class StandingPool {

    private static final Logger log = LoggerFactory.getLogger(StandingPool.class);

    private record Unit(long id, int passedOver) {
    }

    private final JdbcClient jdbc;
    private final DatabaseClock clock;
    private final int cap;

    StandingPool(JdbcClient jdbc, DatabaseClock clock, FrontrowProperties properties) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.cap = properties.poolCap();
    }

    public int cap() {
        return cap;
    }

    /**
     * Takes this many tickets out of the pool for a hold, or refuses.
     *
     * @param order the order they are for, written already in this transaction: its own tickets don't count as held
     *              until they have been taken
     */
    public Fact take(long tierId, int quantity, UUID order) {
        var units = lockUnits(tierId, quantity);
        var refilled = "";
        if (units.size() < quantity) {
            int added = refill(tierId, order);
            refilled = added > 0 ? "; pool refilled +%d from the ledger".formatted(added) : "; the ledger has no more";
            units = lockUnits(tierId, quantity);      // the rows locked above come back too: they are ours
        }
        if (units.size() < quantity) {
            throw new Refused(Refused.Code.SOLD_OUT, units.isEmpty() ? "Standing is sold out"
                    : "Only %d standing left".formatted(units.size()))
                    .because(new Fact("standing", "standing: %d of %d found in the pool%s".formatted(units.size(), quantity, refilled)));
        }
        jdbc.sql("DELETE FROM reservation_units WHERE tier_id = :tier AND id IN (:ids)")
                .param("tier", tierId).param("ids", units.stream().map(Unit::id).toList()).update();
        return new Fact("standing", "standing: %d taken from the pool, %d rows passed over (others are taking them)%s"
                .formatted(quantity, units.getFirst().passedOver(), refilled));
    }

    /** Up to this many rows that nobody else is taking. Never waits. */
    private List<Unit> lockUnits(long tierId, int quantity) {
        return jdbc.sql("""
                WITH mine AS MATERIALIZED (
                    SELECT id FROM reservation_units WHERE tier_id = :tier ORDER BY id LIMIT :quantity
                    FOR UPDATE SKIP LOCKED)
                SELECT id, (SELECT count(*) FROM reservation_units
                            WHERE tier_id = :tier AND id < (SELECT max(id) FROM mine)
                              AND id NOT IN (SELECT id FROM mine))::int AS passed_over
                FROM mine""")
                .param("tier", tierId).param("quantity", quantity).query(Unit.class).list();
    }

    /**
     * Tops the pool up to the cap, never beyond what the ledger can back. The tier's row lock makes refills take
     * turns; the counting is a statement of its own, after the lock is held, so it sees what the refill before it did.
     */
    private int refill(long tierId, UUID order) {
        int onHand = lock(tierId);
        record Counts(int inPool, int inHolds) {
        }
        var counts = jdbc.sql("""
                SELECT (SELECT count(*) FROM reservation_units WHERE tier_id = t.id)::int AS in_pool,
                       (SELECT coalesce(sum(standing_quantity), 0) FROM orders
                         WHERE event_id = t.event_id AND status = 'held' AND expires_at > :now
                           AND id <> :order)::int AS in_holds
                FROM standing_tiers t WHERE t.id = :tier""")
                .param("tier", tierId).param("now", at(clock.read())).param("order", order)
                .query(Counts.class).single();
        int add = Math.min(cap - counts.inPool(), onHand - counts.inPool() - counts.inHolds());
        if (add <= 0) {
            return 0;
        }
        jdbc.sql("INSERT INTO reservation_units (tier_id) SELECT :tier FROM generate_series(1, :add)")
                .param("tier", tierId).param("add", add).update();
        log.info("pool refilled: tier {} +{} (ledger {}, in holds {})", tierId, add, onHand, counts.inHolds());
        return add;
    }

    /** Locks the tier's ledger row; returns what is on hand. */
    public int lock(long tierId) {
        return jdbc.sql("SELECT on_hand FROM standing_tiers WHERE id = :tier FOR UPDATE")
                .param("tier", tierId).query(Integer.class).single();
    }

    /** Takes sold tickets off the ledger. The check constraint refuses a ledger below zero. */
    public void sell(long tierId, int quantity) {
        jdbc.sql("UPDATE standing_tiers SET on_hand = on_hand - :quantity WHERE id = :tier")
                .param("quantity", quantity).param("tier", tierId).update();
    }
}
