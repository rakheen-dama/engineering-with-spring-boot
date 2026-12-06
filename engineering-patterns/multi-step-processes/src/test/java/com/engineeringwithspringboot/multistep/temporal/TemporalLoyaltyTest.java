package com.engineeringwithspringboot.multistep.temporal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.loyalty.LoyaltyAccounts;
import com.engineeringwithspringboot.multistep.loyalty.Tier;
import com.engineeringwithspringboot.multistep.order.OrderRequest;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 9: a completed Temporal order credits the customer's loyalty workflow; a compensated one doesn't. */
class TemporalLoyaltyTest extends OrderContractSupport {

    @Autowired
    LoyaltyAccounts loyalty;

    @Override
    protected String strategy() {
        return "temporal";
    }

    @Test
    void completedOrdersEarnPointsAndRefundedOnesDoNot() {
        var customer = "c-" + UUID.randomUUID();
        var sku = newSku(1);
        long paid = orders.place(strategy(), new OrderRequest(sku, 1, 1_500_00, false, customer));    // €1,500
        awaitStatus(paid, OrderStatus.COMPLETED);
        long outOfStock = orders.place(strategy(), new OrderRequest(sku, 1, 9_000_00, false, customer));   // the stock is gone
        awaitStatus(outOfStock, OrderStatus.COMPENSATED);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(loyalty.get(customer)).isEqualTo(new LoyaltyAccounts.Account(customer, 1_500, Tier.SILVER, 1)));
    }
}
