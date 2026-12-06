package com.engineeringwithspringboot.multistep.compensation;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.SIDE_EFFECT_DONE;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.order.Audit;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.support.Action;
import org.junit.jupiter.api.Test;

/**
 * A step fails for good. Everything that already happened must be undone: the
 * customer's money comes back, the stock comes back, no label stays live, and no
 * confirmation goes out. Compensations can fail and crash too.
 */
public abstract class CompensationContractTest extends OrderContractSupport {

    @Test
    void outOfStockRefundsTheCharge() {
        var sku = newSku(1);
        long id = create(sku, 2);

        startAndSurviveCrash(id);

        assertUndone(awaitStatus(id, OrderStatus.COMPENSATED));
        assertThat(audit.stock(sku)).isEqualTo(1);
    }

    @Test
    void aCourierThatRefusesReleasesStockAndRefunds() {
        var sku = newSku(5);
        long id = create(sku, 2);
        failures.refuseShipping(id);

        startAndSurviveCrash(id);

        assertUndone(awaitStatus(id, OrderStatus.COMPENSATED));
        assertThat(audit.stock(sku)).as("stock put back").isEqualTo(5);
    }

    @Test
    void theProcessDiesHalfwayThroughUndoingAndTheRefundStillHappensOnce() {
        var sku = newSku(5);
        long id = create(sku, 2);
        failures.refuseShipping(id);
        failures.crashOnce(id, Action.REFUND, SIDE_EFFECT_DONE);

        startAndSurviveCrash(id);

        var facts = awaitStatus(id, OrderStatus.COMPENSATED);
        assertUndone(facts);
        assertThat(facts.refunds()).as("refunds").isEqualTo(1);
        assertThat(audit.stock(sku)).isEqualTo(5);
    }

    @Test
    void aRefundThatFailsAFewTimesIsRetriedUntilItGoesThrough() {
        var sku = newSku(1);
        long id = create(sku, 2);
        failures.refundsFail(id, 3);

        startAndSurviveCrash(id);

        var facts = awaitStatus(id, OrderStatus.COMPENSATED);
        assertUndone(facts);
        assertThat(facts.refunds()).as("refunds").isEqualTo(1);
    }

    private static void assertUndone(Audit.OrderFacts facts) {
        assertThat(facts.charges()).as("the order was charged").isEqualTo(1);
        assertThat(facts.netCents()).as("money kept for an order we can't fulfil").isZero();
        assertThat(facts.activeReservations()).as("stock still held").isZero();
        assertThat(facts.activeLabels()).as("labels still live").isZero();
        assertThat(facts.confirmations()).as("confirmation emails").isZero();
    }
}
