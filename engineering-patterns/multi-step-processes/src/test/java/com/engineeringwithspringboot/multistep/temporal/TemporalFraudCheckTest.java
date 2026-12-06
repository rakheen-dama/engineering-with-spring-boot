package com.engineeringwithspringboot.multistep.temporal;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.external.FraudCheck;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import org.junit.jupiter.api.Test;

/** Episode 8: new orders take the new path, so the fraud check really runs for them. */
class TemporalFraudCheckTest extends OrderContractSupport {

    @Override
    protected String strategy() {
        return "temporal";
    }

    @Test
    void aNewOrderOverTheLimitIsRefusedAndRefunded() {
        var sku = newSku(5);
        long id = create(sku, 1, FraudCheck.LIMIT_CENTS + 1, false);

        startAndSurviveCrash(id);

        var facts = awaitStatus(id, OrderStatus.COMPENSATED);
        assertThat(facts.charges()).isEqualTo(1);
        assertThat(facts.netCents()).isZero();
        assertThat(facts.reservations()).as("never got as far as reserving").isZero();
        assertThat(audit.stock(sku)).isEqualTo(5);
    }
}
