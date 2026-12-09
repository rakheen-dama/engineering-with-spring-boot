package com.engineeringwithspringboot.temporal.promise;

import static io.temporal.api.enums.v1.EventType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import com.engineeringwithspringboot.temporal.TemporalReports;
import com.engineeringwithspringboot.temporal.Workers;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import io.temporal.testing.WorkflowReplayer;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 2: a workflow must make the same decisions when it is replayed. Each test stops the
 * order while the parcel is in transit, after the apology and dispatch are in the history.
 */
@TemporalIntegrationTest
abstract class DeliveryPromiseContractTest {

    @Autowired Map<String, PromiseStrategy> strategies;
    @Autowired TemporalReports reports;
    @Autowired WorkflowClient client;
    @Autowired Workers workers;
    @Autowired JdbcClient jdbc;

    private final java.util.List<String> started = new java.util.ArrayList<>();

    abstract String strategy();

    /** The wall-clock order never finishes: its workflow task fails and retries forever. */
    @org.junit.jupiter.api.AfterEach
    void terminateLeftovers() {
        for (var id : started) if (!finished(id)) client.newUntypedWorkflowStub(id).terminate("test done");
    }

    @Test
    void aNewWorkerReplaysTheOrderAndFinishesIt() {
        var orderId = UUID.randomUUID().toString();
        var workflowId = start(orderId);
        awaitInTransit(workflowId);

        workers.restart(); // a deploy: the next workflow task is replayed from the history

        await().atMost(Duration.ofSeconds(30)).until(() -> finished(workflowId)
                || !reports.events(workflowId, EVENT_TYPE_WORKFLOW_TASK_FAILED).isEmpty());
        assertThat(reports.events(workflowId, EVENT_TYPE_WORKFLOW_TASK_FAILED))
                .as("workflow tasks that failed on replay")
                .extracting(e -> e.getWorkflowTaskFailedEventAttributes().getCause() + ": "
                        + e.getWorkflowTaskFailedEventAttributes().getFailure().getMessage())
                .isEmpty();
        await().atMost(Duration.ofSeconds(30)).until(() -> finished(workflowId));
        assertThat(reports.describe(workflowId).getWorkflowExecutionInfo().getStatus())
                .isEqualTo(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_COMPLETED);
        assertThat(steps(orderId)).containsExactly("apologise", "dispatch", "delivered");
    }

    /** The same check without a cluster: the SDK's replayer runs the code against a recorded history. */
    @Test
    void theRecordedHistoryReplaysOffline() throws Exception {
        var workflowId = start(UUID.randomUUID().toString());
        awaitInTransit(workflowId);
        WorkflowReplayer.replayWorkflowExecution(client.fetchHistory(workflowId), strategies.get(strategy()).implementation());
    }

    private String start(String orderId) {
        var workflowId = strategies.get(strategy()).start(orderId);
        started.add(workflowId);
        return workflowId;
    }

    private void awaitInTransit(String workflowId) {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> reports.events(workflowId, EVENT_TYPE_TIMER_STARTED).size() == 2);
    }

    private boolean finished(String workflowId) {
        return reports.describe(workflowId).getWorkflowExecutionInfo().getStatus()
                != WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING;
    }

    private java.util.List<String> steps(String orderId) {
        return jdbc.sql("SELECT step FROM order_steps WHERE order_id = ? ORDER BY id").param(orderId).query(String.class).list();
    }
}
