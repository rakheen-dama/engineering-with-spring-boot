package com.engineeringwithspringboot.contention.inventory;

import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Episode 9, the capstone. Inspired by Shopify's move of inventory reservations
 * from Redis into the same database as the inventory ledger, ported to PostgreSQL.
 *
 * <p>The ideas, each from an earlier episode:
 * <ol>
 *   <li><b>Hold and ledger in one database</b> (ep 7): reserve and claim are each a
 *       single transaction, so a crash can never leave them disagreeing.</li>
 *   <li><b>One row per unit</b> (ep 3): instead of every buyer decrementing one hot
 *       counter row (ep 8), buyers claim <em>different</em> rows from a pool.</li>
 *   <li><b>{@code FOR UPDATE SKIP LOCKED}</b> (ep 4, evolved): a row another buyer has
 *       locked is skipped rather than waited for, so buyers proceed in parallel.</li>
 *   <li><b>A bounded pool</b>: at most {@code cap} unit rows per item, refilled from the
 *       ledger when it runs low, so a 100,000-unit item doesn't mean 100,000 rows.</li>
 *   <li><b>Expiry as data</b> (ep 7): a hold counts only while {@code expires_at > now()}.
 *       An abandoned checkout needs no event to fire; the next refill simply
 *       sees the capacity is free again. A sweeper is housekeeping, not correctness.</li>
 * </ol>
 *
 * <p>Invariant maintained by every transaction:
 * {@code on_hand = pool rows + active held units + free (not yet in the pool)}.
 */
@Component("unit-pool")
public class UnitPoolInventoryStrategy implements InventoryStrategy {

    private record HeldUnits(long itemId, int quantity) {
    }

    private record Counts(int poolRows, int activelyHeld) {
    }

    private final JdbcClient jdbc;
    private final int poolCap;

    UnitPoolInventoryStrategy(JdbcClient jdbc, @Value("${contention.unit-pool.cap:1000}") int poolCap) {
        this.jdbc = jdbc;
        this.poolCap = poolCap;
    }

    @Override
    @Transactional
    public ReserveResult reserve(long itemId, String userId, int quantity, Duration ttl) {
        if (quantity < 1 || quantity > poolCap) {
            throw new IllegalArgumentException("quantity must be 1..%d".formatted(poolCap));
        }

        var units = lockFreeUnits(itemId, quantity);
        if (units.size() < quantity) {
            refill(itemId);                           // pool ran dry: top it up inline, then try again
            units = lockFreeUnits(itemId, quantity);  // rows we already locked come back too - they're ours
            if (units.size() < quantity) {
                return new ReserveResult.OutOfStock();
            }
        }

        jdbc.sql("delete from reservation_units where item_id = :itemId and id in (:unitIds)")
                .param("itemId", itemId)
                .param("unitIds", units)
                .update();

        long holdId = jdbc.sql("""
                        insert into holds (item_id, user_id, quantity, expires_at)
                        values (:itemId, :userId, :quantity, now() + :ttlSeconds * interval '1 second')
                        returning id
                        """)
                .param("itemId", itemId)
                .param("userId", userId)
                .param("quantity", quantity)
                .param("ttlSeconds", ttl.toMillis() / 1000.0)
                .query(Long.class)
                .single();
        return new ReserveResult.Reserved(holdId);
    }

    /** Lock up to {@code quantity} pool rows that nobody else has locked. Never waits. */
    private List<Long> lockFreeUnits(long itemId, int quantity) {
        return jdbc.sql("""
                        select id from reservation_units
                        where item_id = :itemId
                        order by id
                        limit :quantity
                        for update skip locked
                        """)
                .param("itemId", itemId)
                .param("quantity", quantity)
                .query(Long.class)
                .list();
    }

    /**
     * Top the pool up to {@code cap} rows, but never beyond what the ledger can back.
     * The item row lock makes refills for one item take turns, so two refills can't
     * both add the same capacity.
     */
    private void refill(long itemId) {
        // Statement 1: take the item lock. Only after we hold it do we count...
        int onHand = jdbc.sql("select on_hand from inventory_items where id = :itemId for update")
                .param("itemId", itemId)
                .query(Integer.class)
                .optional()
                .orElseThrow(() -> new ItemNotFoundException(itemId));

        // ...in statement 2, so both counts come from one fresh snapshot taken while we hold the lock.
        var counts = jdbc.sql("""
                        select (select count(*) from reservation_units where item_id = :itemId)::int as pool_rows,
                               (select coalesce(sum(quantity), 0) from holds
                                 where item_id = :itemId and status = 'active' and expires_at > now())::int as actively_held
                        """)
                .param("itemId", itemId)
                .query((rs, rowNum) -> new Counts(rs.getInt("pool_rows"), rs.getInt("actively_held")))
                .single();

        int notYetInPool = onHand - counts.poolRows() - counts.activelyHeld();
        int toAdd = Math.min(poolCap - counts.poolRows(), notYetInPool);
        if (toAdd > 0) {
            jdbc.sql("insert into reservation_units (item_id) select :itemId from generate_series(1, :toAdd)")
                    .param("itemId", itemId)
                    .param("toAdd", toAdd)
                    .update();
        }
    }

    @Override
    @Transactional
    public boolean claim(long holdId) {
        var held = jdbc.sql("""
                        update holds set status = 'claimed'
                        where id = :holdId and status = 'active' and expires_at > now()
                        returning item_id, quantity
                        """)
                .param("holdId", holdId)
                .query((rs, rowNum) -> new HeldUnits(rs.getLong("item_id"), rs.getInt("quantity")))
                .optional();
        if (held.isEmpty()) {
            return false;
        }
        jdbc.sql("update inventory_items set on_hand = on_hand - :quantity where id = :itemId")
                .param("quantity", held.get().quantity())
                .param("itemId", held.get().itemId())
                .update();
        return true;
    }

    @Override
    @Transactional
    public boolean release(long holdId) {
        // The units return to "free"; the next refill puts them back in the pool.
        return jdbc.sql("update holds set status = 'released' where id = :holdId and status = 'active'")
                .param("holdId", holdId)
                .update() == 1;
    }
}
