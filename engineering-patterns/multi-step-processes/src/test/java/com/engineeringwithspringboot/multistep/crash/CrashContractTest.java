package com.engineeringwithspringboot.multistep.crash;

import static com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.order.Audit;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import com.engineeringwithspringboot.multistep.support.Action;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The process dies <em>between</em> steps: the last step finished (and, if the strategy
 * keeps records, was recorded), the next one never started. A restart must finish the order.
 */
public abstract class CrashContractTest extends OrderContractSupport {

    @Test
    void anOrderWithNoFailuresIsFulfilled() {
        var sku = newSku(5);
        long id = create(sku, 2);

        startAndSurviveCrash(id);

        assertFulfilledOnce(awaitStatus(id, OrderStatus.COMPLETED));
        assertThat(inventory_left(sku)).isEqualTo(3);
    }

    @Test
    void theProcessDiesAfterSavingTheOrderBeforeHandingItOff() {
        var sku = newSku(5);
        long id = create(sku, 2);   // saved... and the process dies before start() runs

        assertFulfilledOnce(awaitStatus(id, OrderStatus.COMPLETED));
        assertThat(inventory_left(sku)).isEqualTo(3);
    }

    @ParameterizedTest(name = "crash after {0}")
    @EnumSource(value = Action.class, names = {"CHARGE", "RESERVE", "LABEL"})
    void theProcessDiesBetweenStepsAndTheOrderStillCompletes(Action lastFinishedStep) {
        var sku = newSku(5);
        long id = create(sku, 2);
        failures.crashOnce(id, lastFinishedStep, STEP_RECORDED);

        startAndSurviveCrash(id);

        assertFulfilledOnce(awaitStatus(id, OrderStatus.COMPLETED));
        assertThat(inventory_left(sku)).isEqualTo(3);
    }

    private int inventory_left(String sku) {
        return audit.stock(sku);
    }

    private static void assertFulfilledOnce(Audit.OrderFacts facts) {
        assertThat(facts.charges()).as("charges").isEqualTo(1);
        assertThat(facts.netCents()).as("money kept").isEqualTo(4_999);
        assertThat(facts.activeReservations()).as("reservations").isEqualTo(1);
        assertThat(facts.activeLabels()).as("shipping labels").isEqualTo(1);
        assertThat(facts.confirmations()).as("confirmation emails").isEqualTo(1);
    }
}
