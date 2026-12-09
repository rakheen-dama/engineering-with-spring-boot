package com.engineeringwithspringboot.temporal.orders;

import static io.temporal.api.enums.v1.EventType.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import com.engineeringwithspringboot.temporal.TemporalReports;
import com.engineeringwithspringboot.temporal.TemporalStore;
import com.engineeringwithspringboot.temporal.TestHooks.HoldStep;
import com.engineeringwithspringboot.temporal.Workers;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 1: an order as a workflow, and the event history Temporal keeps for it. */
@TemporalIntegrationTest
class OrderHistoryTest {

    @Autowired DurableOrders orders;
    @Autowired WorkflowClient client;
    @Autowired TemporalReports reports;
    @Autowired TemporalStore store;
    @Autowired Workers workers;
    @Autowired HoldStep holdStep;
    @Autowired JdbcClient jdbc;

    @AfterEach
    void disarm() {
        holdStep.disarm();
    }

    @Test
    void everyActivityIsThreeEventsInTheHistory() throws Exception {
        var orderId = UUID.randomUUID().toString();
        var workflowId = orders.place(new OrderRequest(orderId, "SKU-1", 4_999));

        assertThat(result(workflowId)).isEqualTo("TRACK-" + orderId);

        var types = reports.history(workflowId).stream().map(e -> e.getEventType()).toList();
        assertThat(types).first().isEqualTo(EVENT_TYPE_WORKFLOW_EXECUTION_STARTED);
        assertThat(types).last().isEqualTo(EVENT_TYPE_WORKFLOW_EXECUTION_COMPLETED);
        assertThat(reports.events(workflowId, EVENT_TYPE_ACTIVITY_TASK_SCHEDULED))
                .extracting(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName())
                .containsExactly("Charge", "Reserve", "Ship");
        assertThat(count(types, EVENT_TYPE_ACTIVITY_TASK_STARTED)).isEqualTo(3);
        assertThat(count(types, EVENT_TYPE_ACTIVITY_TASK_COMPLETED)).isEqualTo(3);
        // One workflow task to start, one after each activity: the worker decides, Temporal records.
        assertThat(count(types, EVENT_TYPE_WORKFLOW_TASK_COMPLETED)).isEqualTo(4);

        var info = reports.describe(workflowId).getWorkflowExecutionInfo();
        assertThat(info.getStatus()).isEqualTo(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_COMPLETED);
        assertThat(info.getHistoryLength()).isEqualTo(types.size());

        // Where Temporal keeps it: one row in `executions` on one of the 16 shards, and the events in
        // `history_node`, written in batches (one row per transaction, not one per event).
        assertThat(store.shardOf(workflowId)).isBetween(1, 16);
        assertThat(store.historyNodes(workflowId)).isBetween(1, types.size() - 1);
    }

    @Test
    void aFreshWorkerCarriesOnWithoutRepeatingCompletedSteps() throws Exception {
        var orderId = UUID.randomUUID().toString();
        holdStep.arm(orderId, "ship");
        var workflowId = orders.place(new OrderRequest(orderId, "SKU-1", 4_999));
        holdStep.awaitReached();

        workers.restart();       // the process dies with `ship` in flight; a new one starts
        holdStep.disarm();

        assertThat(result(workflowId)).isEqualTo("TRACK-" + orderId);
        assertThat(reports.events(workflowId, EVENT_TYPE_ACTIVITY_TASK_SCHEDULED))
                .extracting(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName())
                .containsExactly("Charge", "Reserve", "Ship");
        assertThat(steps(orderId, "charge")).isEqualTo(1);
        assertThat(steps(orderId, "reserve")).isEqualTo(1);
        // `ship` was in flight, so Temporal retried it: the history keeps the attempt number.
        var shipStarted = reports.events(workflowId, EVENT_TYPE_ACTIVITY_TASK_STARTED).getLast();
        assertThat(shipStarted.getActivityTaskStartedEventAttributes().getAttempt()).isGreaterThan(1);
    }

    private String result(String workflowId) throws Exception {
        return client.newUntypedWorkflowStub(workflowId).getResult(60, TimeUnit.SECONDS, String.class);
    }

    private int steps(String orderId, String step) {
        return jdbc.sql("SELECT count(*) FROM order_steps WHERE order_id = ? AND step = ?")
                .params(orderId, step).query(Integer.class).single();
    }

    private static long count(java.util.List<EventType> types, EventType type) {
        return types.stream().filter(t -> t == type).count();
    }
}
