package com.engineeringwithspringboot.multistep.order;

import com.engineeringwithspringboot.multistep.MultiStepProperties;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * All the SQL for the orders table. Every state change is a conditional UPDATE
 * ("only if the order is still where I think it is"), so two drivers that both
 * believe they own an order cannot overwrite each other.
 */
@Component
public class OrderStore {

    private final JdbcClient jdbc;
    private final long leaseMillis;

    public OrderStore(JdbcClient jdbc, MultiStepProperties properties) {
        this.jdbc = jdbc;
        this.leaseMillis = properties.lease().toMillis();
    }

    public long create(String strategy, OrderRequest request) {
        return jdbc.sql("""
                        insert into orders (strategy, sku, quantity, amount_cents, pick_required, customer_id, status, lease_until)
                        values (:strategy, :sku, :quantity, :amount, :pick, :customer, 'IN_PROGRESS',
                                now() + :leaseMillis * interval '1 millisecond')
                        returning id
                        """)
                .param("strategy", strategy)
                .param("sku", request.sku())
                .param("quantity", request.quantity())
                .param("amount", request.amountCents())
                .param("pick", request.pickRequired())
                .param("customer", request.customerId())
                .param("leaseMillis", leaseMillis)
                .query(Long.class)
                .single();
    }

    public Order get(long id) {
        return jdbc.sql("""
                        select id, strategy, sku, quantity, amount_cents, pick_required, status, next_step, undo_step, attempts, customer_id
                        from orders where id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> new Order(
                        rs.getLong("id"),
                        rs.getString("strategy"),
                        rs.getString("sku"),
                        rs.getInt("quantity"),
                        rs.getLong("amount_cents"),
                        rs.getBoolean("pick_required"),
                        OrderStatus.valueOf(rs.getString("status")),
                        Step.valueOf(rs.getString("next_step")),
                        rs.getString("undo_step") == null ? null : Step.valueOf(rs.getString("undo_step")),
                        rs.getInt("attempts"),
                        rs.getString("customer_id")))
                .optional()
                .orElseThrow(() -> new OrderNotFoundException(id));
    }

    /** The checkpoint: step {@code from} is done, {@code to} is next. False if someone else moved the order on. */
    public boolean advance(long id, Step from, Step to) {
        return jdbc.sql("""
                        update orders
                        set next_step = :to, attempts = 0, updated_at = now(),
                            lease_until = now() + :leaseMillis * interval '1 millisecond'
                        where id = :id and status = 'IN_PROGRESS' and next_step = :from
                        """)
                .param("id", id)
                .param("from", from.name())
                .param("to", to.name())
                .param("leaseMillis", leaseMillis)
                .update() == 1;
    }

    public void finish(long id, OrderStatus status) {
        jdbc.sql("update orders set status = :status, lease_until = null, wake_at = null, updated_at = now() where id = :id")
                .param("id", id)
                .param("status", status.name())
                .update();
    }

    /**
     * Asynchronous strategies (choreography, Temporal): the order has been handed to
     * the outbox or the workflow engine, which now owns it. Until then the lease from
     * {@link #create} covers the hand-off, so a crash before it gets retried.
     */
    public void handedOff(long id) {
        jdbc.sql("update orders set lease_until = null, updated_at = now() where id = :id and status = 'IN_PROGRESS'")
                .param("id", id)
                .update();
    }

    /**
     * Recovery: claim up to {@code limit} orders of one strategy whose driver's lease ran out.
     * {@code SKIP LOCKED} lets several pollers (several app instances) share the work.
     */
    public List<Long> claimStalled(String strategy, int limit) {
        return jdbc.sql("""
                        update orders
                        set lease_until = now() + :leaseMillis * interval '1 millisecond',
                            attempts = attempts + 1, updated_at = now()
                        where id in (
                            select id from orders
                            where strategy = :strategy
                              and status in ('IN_PROGRESS', 'COMPENSATING')
                              and lease_until < now()
                            order by id
                            limit :limit
                            for update skip locked)
                        returning id
                        """)
                .param("strategy", strategy)
                .param("limit", limit)
                .param("leaseMillis", leaseMillis)
                .query(Long.class)
                .list();
    }

    // ── Episode 4: compensation ─────────────────────────────────────────

    /** Step {@code failed} failed for good: stop going forward, start undoing from {@code undoFrom}. */
    public boolean startCompensating(long id, Step failed, @Nullable Step undoFrom) {
        return jdbc.sql("""
                        update orders
                        set status = 'COMPENSATING', undo_step = :undo, attempts = 0, updated_at = now(),
                            lease_until = now() + :leaseMillis * interval '1 millisecond'
                        where id = :id and status = 'IN_PROGRESS' and next_step = :failed
                        """)
                .param("id", id)
                .param("failed", failed.name())
                .param("undo", undoFrom == null ? null : undoFrom.name())
                .param("leaseMillis", leaseMillis)
                .update() == 1;
    }

    /** The checkpoint going backwards: {@code undone} has been undone, {@code next} (maybe none) is next. */
    public boolean undone(long id, Step undone, @Nullable Step next) {
        return jdbc.sql("""
                        update orders
                        set undo_step = :next, attempts = 0, updated_at = now(),
                            lease_until = now() + :leaseMillis * interval '1 millisecond'
                        where id = :id and status = 'COMPENSATING' and undo_step = :undone
                        """)
                .param("id", id)
                .param("undone", undone.name())
                .param("next", next == null ? null : next.name())
                .param("leaseMillis", leaseMillis)
                .update() == 1;
    }

    // ── Episode 5: waiting for the warehouse ────────────────────────────

    /** Park the order until the pick arrives or the deadline passes. Nobody holds a lease while it waits. */
    public boolean awaitPick(long id, Duration deadline) {
        return jdbc.sql("""
                        update orders
                        set status = 'AWAITING_PICK', lease_until = null, updated_at = now(),
                            wake_at = now() + :deadlineMillis * interval '1 millisecond'
                        where id = :id and status = 'IN_PROGRESS' and next_step = 'PICK'
                        """)
                .param("id", id)
                .param("deadlineMillis", deadline.toMillis())
                .update() == 1;
    }

    /**
     * The pick arrived. Accepted while the order is parked, or still on its way to
     * parking (next step PICK). Only the first pick changes a row, and none does once
     * the deadline poller has switched the order to COMPENSATING.
     */
    public boolean picked(long id) {
        return jdbc.sql("""
                        update orders
                        set status = 'IN_PROGRESS', next_step = 'EMAIL', wake_at = null, updated_at = now(),
                            lease_until = now() + :leaseMillis * interval '1 millisecond'
                        where id = :id
                          and (status = 'AWAITING_PICK' or (status = 'IN_PROGRESS' and next_step = 'PICK'))
                        """)
                .param("id", id)
                .param("leaseMillis", leaseMillis)
                .update() == 1;
    }

    /** The deadline passed with no pick: switch every such order of this strategy to compensating. */
    public List<Long> expirePickDeadlines(String strategy) {
        return jdbc.sql("""
                        update orders
                        set status = 'COMPENSATING', undo_step = 'LABEL', wake_at = null, attempts = 0, updated_at = now(),
                            lease_until = now() + :leaseMillis * interval '1 millisecond'
                        where strategy = :strategy and status = 'AWAITING_PICK' and wake_at < now()
                        returning id
                        """)
                .param("strategy", strategy)
                .param("leaseMillis", leaseMillis)
                .query(Long.class)
                .list();
    }

    /** For strategies that keep their own progress elsewhere (memory, Temporal) and only report it here. */
    public void markAwaitingPick(long id) {
        jdbc.sql("update orders set status = 'AWAITING_PICK', next_step = 'PICK', lease_until = null, updated_at = now() where id = :id")
                .param("id", id)
                .update();
    }
}
