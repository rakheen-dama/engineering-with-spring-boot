package com.engineeringwithspringboot.temporal.deploys;

import static io.temporal.api.enums.v1.EventType.EVENT_TYPE_WORKFLOW_TASK_FAILED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import com.engineeringwithspringboot.temporal.TemporalReports;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 10: shipping new workflow code while workflows are in flight. Each test gets its own
 * task queue (and deployment), launched on release 1.
 */
@TemporalIntegrationTest
abstract class DeployContractTest {

    @Autowired Map<String, DeployStrategy> strategies;
    @Autowired TemporalReports reports;
    @Autowired WorkflowClient client;
    @Autowired JdbcClient jdbc;

    Release release;

    abstract String strategy();

    @BeforeEach
    void launch() {
        release = strategies.get(strategy()).open(UUID.randomUUID().toString().substring(0, 8));
        release.launch();
    }

    @AfterEach
    void close() {
        release.close();
    }

    @Test
    void anOrderInFlightFinishesOnTheCodeItStartedWith() {
        var inFlight = UUID.randomUUID().toString();
        var workflowId = release.startOrder(inFlight);
        await().atMost(Duration.ofSeconds(20)).until(() -> steps(inFlight).contains("reserve"));

        release.deploy();
        release.dispatched(inFlight);

        await().atMost(Duration.ofSeconds(30)).until(() -> finished(workflowId)
                || !reports.events(workflowId, EVENT_TYPE_WORKFLOW_TASK_FAILED).isEmpty());
        assertThat(reports.events(workflowId, EVENT_TYPE_WORKFLOW_TASK_FAILED))
                .as("workflow tasks of the in-flight order that failed after the deploy")
                .extracting(e -> e.getWorkflowTaskFailedEventAttributes().getCause() + ": "
                        + e.getWorkflowTaskFailedEventAttributes().getFailure().getMessage())
                .isEmpty();
        await().atMost(Duration.ofSeconds(30)).until(() -> finished(workflowId));
        assertThat(steps(inFlight)).containsExactly("reserve", "send");
    }

    @Test
    void anOrderStartedAfterTheDeployRunsTheNewCode() {
        release.deploy();
        var orderId = UUID.randomUUID().toString();
        var workflowId = release.startOrder(orderId);
        release.dispatched(orderId);

        await().atMost(Duration.ofSeconds(30)).until(() -> finished(workflowId));
        assertThat(steps(orderId)).containsExactly("fraud-check", "reserve", "send");
    }

    /** The run is terminated in the ❌ case: it would retry its failing workflow task for ever. */
    @AfterEach
    void terminateStuckRuns() {
        // Each test's task queue is new, so anything still open here belongs to this test.
        client.listExecutions("TaskQueue = '" + release.taskQueue() + "' AND ExecutionStatus = 'Running'")
                .forEach(e -> client.newUntypedWorkflowStub(e.getExecution().getWorkflowId()).terminate("test done"));
    }

    boolean finished(String workflowId) {
        return reports.describe(workflowId).getWorkflowExecutionInfo().getStatus()
                != WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING;
    }

    List<String> steps(String orderId) {
        return jdbc.sql("SELECT step FROM order_steps WHERE order_id = ? ORDER BY id").param(orderId).query(String.class).list();
    }
}
