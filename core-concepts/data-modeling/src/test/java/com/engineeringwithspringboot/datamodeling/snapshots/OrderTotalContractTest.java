package com.engineeringwithspringboot.datamodeling.snapshots;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4b: after a price change, an order placed earlier still totals <b>what the buyer paid</b>, and a new
 * order uses the new price.
 */
@DataModelingTest
public abstract class OrderTotalContractTest {

    @Autowired Map<String, Orders> options;

    protected abstract String strategy();

    @Test
    void anOldOrderKeepsThePriceItWasPlacedAt() {
        var orders = options.get(strategy());
        long lamp = orders.createProduct("Lamp", 2_500);
        long before = orders.placeOrder(lamp, 2);

        orders.changePrice(lamp, 3_000);
        long after = orders.placeOrder(lamp, 2);

        assertThat(orders.totalCents(before)).as("total of the order placed at 25.00 each, after the price went to 30.00")
                .isEqualTo(5_000);
        assertThat(orders.totalCents(after)).as("total of an order placed at the new price").isEqualTo(6_000);
    }
}
