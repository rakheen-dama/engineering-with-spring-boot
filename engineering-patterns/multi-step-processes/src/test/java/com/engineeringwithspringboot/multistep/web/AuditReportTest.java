package com.engineeringwithspringboot.multistep.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.order.Audit;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import org.junit.jupiter.api.Test;

/** The load tests' scoreboard: one row per strategy, narrowed to one run's SKU. */
class AuditReportTest extends OrderContractSupport {

    @Override
    protected String strategy() {
        return "naive";
    }

    @Test
    void aRunsReportCountsOnlyThatRunsOrdersAndFlagsChargedOrdersThatNeverFinished() {
        var sku = newSku(5);
        long completed = create(sku, 1);
        startAndSurviveCrash(completed);
        long stuck = create(sku, 1);
        failures.crashOnce(stuck, com.engineeringwithspringboot.multistep.support.Action.CHARGE,
                com.engineeringwithspringboot.multistep.support.FailureInjector.Moment.STEP_RECORDED);
        startAndSurviveCrash(stuck);                                   // naive: charged, then the process "died"
        startAndSurviveCrash(create(newSku(5), 1));                    // another run's order

        assertThat(audit.facts(completed).status()).isEqualTo(OrderStatus.COMPLETED);
        assertThat(audit.report(sku)).containsExactly(
                new Audit.Violations("naive", 2, 1, 0, 1, 1, 0, 0, 0));
    }
}
