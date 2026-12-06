package com.engineeringwithspringboot.multistep.loyalty;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Read side of the loyalty tables, for the API and the tests. */
@Component
public class LoyaltyAccounts {

    public record Account(String customerId, long points, Tier tier, long ordersCredited) {
    }

    private final JdbcClient jdbc;

    public LoyaltyAccounts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Account get(String customerId) {
        return jdbc.sql("""
                        select :customer as customer_id,
                               coalesce((select points from loyalty_accounts where customer_id = :customer), 0) as points,
                               coalesce((select tier from loyalty_accounts where customer_id = :customer), 'BRONZE') as tier,
                               (select count(*) from loyalty_awards where customer_id = :customer) as credited
                        """)
                .param("customer", customerId)
                .query((rs, n) -> new Account(rs.getString("customer_id"), rs.getLong("points"),
                        Tier.valueOf(rs.getString("tier")), rs.getLong("credited")))
                .single();
    }
}
