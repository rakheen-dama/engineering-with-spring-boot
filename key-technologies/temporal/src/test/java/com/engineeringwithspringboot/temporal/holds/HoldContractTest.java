package com.engineeringwithspringboot.temporal.holds;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.temporal.TemporalIntegrationTest;
import com.engineeringwithspringboot.temporal.TemporalReports;
import com.engineeringwithspringboot.temporal.TemporalStore;
import io.temporal.api.enums.v1.TaskQueueType;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 4: a waiting workflow should cost a row in Temporal's database, not a worker. */
@TemporalIntegrationTest
abstract class HoldContractTest {

    /** Twice the worker's activity slots. */
    static final int HOLDS = 2 * HoldStrategy.ACTIVITY_SLOTS;

    @Autowired Map<String, HoldStrategy> strategies;
    @Autowired TemporalReports reports;
    @Autowired TemporalStore store;
    @Autowired WorkflowClient client;
    @Autowired JdbcClient jdbc;

    private final List<String> started = new ArrayList<>();

    abstract String strategy();

    @AfterEach
    void terminateLeftovers() {
        for (var id : started) {
            var status = reports.describe(id).getWorkflowExecutionInfo().getStatus();
            if (status == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING) client.newUntypedWorkflowStub(id).terminate("test done");
        }
    }

    @Test
    void everyOpenHoldWaitsOnADurableTimerNotOnAWorker() {
        var ids = IntStream.range(0, HOLDS).mapToObj(i -> hold(UUID.randomUUID().toString(), Duration.ofMinutes(1))).toList();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(ids).as("what each open hold is waiting on")
                        .extracting(this::waitingOn)
                        .containsOnly("1 timer, no activities"));
        assertThat(reports.backlog(strategy(), TaskQueueType.TASK_QUEUE_TYPE_ACTIVITY))
                .as("activity tasks queued for a free slot").isZero();
    }

    @Test
    void aPaidHoldIsConfirmedAndAnUnpaidOneIsReleased() throws Exception {
        var paidHold = UUID.randomUUID().toString();
        var unpaidHold = UUID.randomUUID().toString();
        var paidId = hold(paidHold, Duration.ofSeconds(10)); // room to pay, even on a slow runner
        var unpaidId = hold(unpaidHold, Duration.ofSeconds(3));
        await().atMost(Duration.ofSeconds(10)).until(() -> status(paidHold) != null);

        strategies.get(strategy()).paid(paidHold);

        assertThat(result(paidId)).isEqualTo("PAID");
        assertThat(result(unpaidId)).isEqualTo("RELEASED");
        assertThat(status(paidHold)).isEqualTo("PAID");
        assertThat(status(unpaidHold)).isEqualTo("RELEASED");
    }

    /** From Temporal's own records: pending activities (DescribeWorkflowExecution) and timers (timer_info_maps). */
    private String waitingOn(String workflowId) {
        var activities = reports.describe(workflowId).getPendingActivitiesList().stream()
                .map(a -> a.getActivityType().getName() + " " + a.getState().name().replace("PENDING_ACTIVITY_STATE_", ""))
                .toList();
        var timers = store.pendingTimers(workflowId);
        return timers + (timers == 1 ? " timer, " : " timers, ") + (activities.isEmpty() ? "no activities" : activities);
    }

    private String hold(String holdId, Duration holdFor) {
        var workflowId = strategies.get(strategy()).hold(holdId, holdFor);
        started.add(workflowId);
        return workflowId;
    }

    private String result(String workflowId) throws Exception {
        return client.newUntypedWorkflowStub(workflowId).getResult(30, TimeUnit.SECONDS, String.class);
    }

    private String status(String holdId) {
        return jdbc.sql("SELECT status FROM holds WHERE hold_id = ?").param(holdId).query(String.class).optional().orElse(null);
    }
}
