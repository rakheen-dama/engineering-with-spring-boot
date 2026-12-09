package com.engineeringwithspringboot.temporal.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import com.engineeringwithspringboot.temporal.TemporalReports;
import io.temporal.client.WorkflowClient;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 5: how the outside world reaches a waiting workflow, measured by the history it leaves. */
@TemporalIntegrationTest
abstract class DeliveryContractTest {

    /** A delivered order's whole history with a signal is 15 events. A wait must not add to it. */
    static final int HISTORY_BUDGET = 20;

    @Autowired Map<String, DeliveryStrategy> strategies;
    @Autowired TemporalReports reports;
    @Autowired WorkflowClient client;

    abstract String strategy();

    @Test
    void theHistoryDoesNotGrowWithTheTimeInTransit() throws Exception {
        var orderId = UUID.randomUUID().toString();
        var workflowId = strategy(s -> s.track(orderId));

        Thread.sleep(5_000); // the parcel is in transit (the test's clock, not the workflow's)
        strategies.get(strategy()).carrierDelivered(orderId);
        client.newUntypedWorkflowStub(workflowId).getResult(30, TimeUnit.SECONDS, Void.class);

        assertThat(reports.describe(workflowId).getWorkflowExecutionInfo().getHistoryLength())
                .as("events in the history of a parcel that took 5 s").isLessThanOrEqualTo(HISTORY_BUDGET);
    }

    @Test
    void readingTheStatusLeavesNoTraceInTheHistory() throws Exception {
        var orderId = UUID.randomUUID().toString();
        var workflowId = strategy(s -> s.track(orderId));
        strategies.get(strategy()).carrierDelivered(orderId);
        client.newUntypedWorkflowStub(workflowId).getResult(30, TimeUnit.SECONDS, Void.class);
        var before = reports.describe(workflowId).getWorkflowExecutionInfo().getHistoryLength();

        for (int i = 0; i < 10; i++) assertThat(strategies.get(strategy()).status(orderId)).isEqualTo("REVIEW_REQUESTED");

        assertThat(reports.describe(workflowId).getWorkflowExecutionInfo().getHistoryLength()).isEqualTo(before);
    }

    private String strategy(java.util.function.Function<DeliveryStrategy, String> action) {
        return action.apply(strategies.get(strategy()));
    }
}
