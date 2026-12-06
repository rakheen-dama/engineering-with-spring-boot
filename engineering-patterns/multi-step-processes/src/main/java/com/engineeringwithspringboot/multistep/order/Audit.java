package com.engineeringwithspringboot.multistep.order;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads what the outside world actually did, straight from the fakes' tables.
 * Tests assert on this, and {@code GET /audit} reports the invariants after a load test.
 */
@Component
public class Audit {

    private final JdbcClient jdbc;

    public Audit(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record OrderFacts(
            OrderStatus status,
            int charges, long chargedCents,
            int refunds, long refundedCents,
            int reservations, int activeReservations,
            int labels, int activeLabels,
            int confirmations) {

        public long netCents() {
            return chargedCents - refundedCents;
        }
    }

    public OrderFacts facts(long orderId) {
        return jdbc.sql("""
                        select o.status,
                          (select count(*)                       from gateway_charges where order_id = o.id) as charges,
                          (select coalesce(sum(amount_cents), 0) from gateway_charges where order_id = o.id) as charged,
                          (select count(*)                       from gateway_refunds where order_id = o.id) as refunds,
                          (select coalesce(sum(amount_cents), 0) from gateway_refunds where order_id = o.id) as refunded,
                          (select count(*) from reservations    where order_id = o.id) as reservations,
                          (select count(*) from reservations    where order_id = o.id and released_at is null) as active_reservations,
                          (select count(*) from shipping_labels where order_id = o.id) as labels,
                          (select count(*) from shipping_labels where order_id = o.id and voided_at is null) as active_labels,
                          (select count(*) from emails_sent     where order_id = o.id and kind = 'CONFIRMATION') as confirmations
                        from orders o where o.id = :id
                        """)
                .param("id", orderId)
                .query((rs, n) -> new OrderFacts(
                        OrderStatus.valueOf(rs.getString("status")),
                        rs.getInt("charges"), rs.getLong("charged"),
                        rs.getInt("refunds"), rs.getLong("refunded"),
                        rs.getInt("reservations"), rs.getInt("active_reservations"),
                        rs.getInt("labels"), rs.getInt("active_labels"),
                        rs.getInt("confirmations")))
                .optional()
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    public int stock(String sku) {
        return jdbc.sql("select available from stock where sku = :sku").param("sku", sku).query(Integer.class).single();
    }

    /** Invariant violations per strategy: what a customer or the finance team would complain about. */
    public record Violations(
            String strategy, long orders, long completed, long compensated, long unfinished,
            long unfinishedButCharged, long doubleCharged, long chargedButNotFulfilled, long duplicateEmails) {
    }

    public List<Violations> report() {
        return report(null);
    }

    /** {@code sku} narrows the report to one load-test run (each k6 run uses its own SKU). */
    public List<Violations> report(@Nullable String sku) {
        return jdbc.sql("""
                        with facts as (
                          select o.id, o.strategy, o.status, o.amount_cents,
                            (select count(*) from gateway_charges c where c.order_id = o.id) as charges,
                            (select coalesce(sum(amount_cents), 0) from gateway_charges c where c.order_id = o.id)
                              - (select coalesce(sum(amount_cents), 0) from gateway_refunds r where r.order_id = o.id) as net,
                            (select count(*) from emails_sent e where e.order_id = o.id and e.kind = 'CONFIRMATION') as emails
                          from orders o
                          where cast(:sku as text) is null or o.sku = :sku
                        )
                        select strategy,
                          count(*) as orders,
                          count(*) filter (where status = 'COMPLETED') as completed,
                          count(*) filter (where status = 'COMPENSATED') as compensated,
                          count(*) filter (where status in ('IN_PROGRESS', 'AWAITING_PICK', 'COMPENSATING')) as unfinished,
                          count(*) filter (where net > 0 and status in ('IN_PROGRESS', 'AWAITING_PICK', 'COMPENSATING')) as unfinished_charged,
                          count(*) filter (where charges > 1) as double_charged,
                          count(*) filter (where net > 0 and status <> 'COMPLETED'
                                             and status not in ('IN_PROGRESS', 'AWAITING_PICK', 'COMPENSATING')) as charged_not_fulfilled,
                          count(*) filter (where emails > 1) as duplicate_emails
                        from facts group by strategy order by strategy
                        """)
                .param("sku", sku)
                .query((rs, n) -> new Violations(
                        rs.getString("strategy"), rs.getLong("orders"), rs.getLong("completed"),
                        rs.getLong("compensated"), rs.getLong("unfinished"), rs.getLong("unfinished_charged"),
                        rs.getLong("double_charged"),
                        rs.getLong("charged_not_fulfilled"), rs.getLong("duplicate_emails")))
                .list();
    }
}
