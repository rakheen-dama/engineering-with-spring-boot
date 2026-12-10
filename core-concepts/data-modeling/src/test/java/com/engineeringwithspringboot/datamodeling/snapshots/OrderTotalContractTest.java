package com.engineeringwithspringboot.datamodeling.snapshots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import com.engineeringwithspringboot.datamodeling.web.NotFound;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 4b: after a price change, an order placed earlier still totals <b>what the buyer paid</b>, and a new
 * order uses the new price.
 */
@DataModelingTest
public abstract class OrderTotalContractTest {

    @Autowired Map<String, Orders> options;
    @Autowired JdbcClient jdbc;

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

    @Test
    void aLargeOrderTotalsWithoutOverflowing() {
        var orders = options.get(strategy());
        long piano = orders.createProduct("Piano", 50_000);

        long order = orders.placeOrder(piano, 50_000);

        assertThat(orders.totalCents(order)).as("50,000 x 500.00, past the range of a Postgres integer")
                .isEqualTo(2_500_000_000L);
    }

    @Test
    void anOrderForAProductThatDoesNotExistIsRefusedAndLeavesNothingBehind() {
        var orders = options.get(strategy());

        assertThatThrownBy(() -> orders.placeOrder(-1, 2)).isInstanceOf(NotFound.class);
        assertThat(jdbc.sql("SELECT count(*) FROM " + orders.schema() + ".orders o WHERE NOT EXISTS ("
                + "SELECT 1 FROM " + orders.schema() + ".order_lines l WHERE l.order_id = o.id)")
                .query(Long.class).single()).as("orders without lines").isZero();
    }

    @Test
    void theTotalOfAnOrderThatDoesNotExistIsNotFound() {
        assertThatThrownBy(() -> options.get(strategy()).totalCents(-1)).isInstanceOf(NotFound.class);
    }
}
