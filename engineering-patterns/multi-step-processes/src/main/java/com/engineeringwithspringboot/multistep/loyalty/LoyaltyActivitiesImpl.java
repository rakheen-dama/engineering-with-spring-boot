package com.engineeringwithspringboot.multistep.loyalty;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class LoyaltyActivitiesImpl implements LoyaltyActivities {

    private final JdbcClient jdbc;

    public LoyaltyActivitiesImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long award(String customerId, long orderId, long amountCents) {
        // One statement: record the award (once per order) and add exactly what was recorded.
        return jdbc.sql("""
                        with award as (
                            insert into loyalty_awards (customer_id, order_id, points)
                            values (:customer, :orderId, :points)
                            on conflict do nothing
                            returning points
                        )
                        insert into loyalty_accounts (customer_id, points)
                        values (:customer, coalesce((select points from award), 0))
                        on conflict (customer_id) do update
                            set points = loyalty_accounts.points + excluded.points, updated_at = now()
                        returning points
                        """)
                .param("customer", customerId)
                .param("orderId", orderId)
                .param("points", Tier.pointsFor(amountCents))
                .query(Long.class)
                .single();
    }

    @Override
    public void changeTier(String customerId, Tier tier) {
        jdbc.sql("update loyalty_accounts set tier = :tier, updated_at = now() where customer_id = :customer")
                .param("tier", tier.name())
                .param("customer", customerId)
                .update();
    }

    @Override
    public void expirePoints(String customerId) {
        jdbc.sql("update loyalty_accounts set points = 0, tier = 'BRONZE', updated_at = now() where customer_id = :customer")
                .param("customer", customerId)
                .update();
    }
}
