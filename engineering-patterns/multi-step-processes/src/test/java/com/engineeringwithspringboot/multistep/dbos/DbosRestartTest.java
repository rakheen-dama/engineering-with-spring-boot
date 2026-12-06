package com.engineeringwithspringboot.multistep.dbos;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.multistep.OrderContractSupport;
import com.engineeringwithspringboot.multistep.order.OrderStatus;
import dev.dbos.transact.workflow.StepInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 10: shut DBOS down while an order waits for the warehouse, start a new DBOS
 * with the same executor id, and the order carries on. The steps it had already run
 * come back from Postgres; none of them runs twice.
 */
class DbosRestartTest extends OrderContractSupport {

    @Autowired
    DbosRuntime runtime;

    @Override
    protected String strategy() {
        return "dbos";
    }

    @Test
    void aRestartedInstanceResumesTheOrderWithoutRepeatingAnything() {
        var sku = newSku(5);
        long id = create(sku, 2, 4_999, true);
        startAndSurviveCrash(id);
        awaitStatus(id, OrderStatus.AWAITING_PICK);

        runtime.stop();      // the process dies mid-workflow
        runtime.start();     // a new one launches and resumes this executor's pending workflows

        orders.picked(id);

        var facts = awaitStatus(id, OrderStatus.COMPLETED);
        assertThat(facts.charges()).as("charges").isEqualTo(1);
        assertThat(facts.reservations()).as("reservations").isEqualTo(1);
        assertThat(facts.labels()).as("labels").isEqualTo(1);
        assertThat(facts.confirmations()).as("confirmation emails").isEqualTo(1);

        // What DBOS recorded: one result per step, in order.
        assertThat(runtime.dbos().listWorkflowSteps(DbosStrategy.workflowId(id)))
                .extracting(StepInfo::functionName)
                .containsSubsequence("charge", "reserve", "createLabel", "markAwaitingPick", "sendConfirmation", "finish")
                .containsOnlyOnce("charge", "reserve", "createLabel");
    }
}
