package com.engineeringwithspringboot.multistep.loyalty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.multistep.MultiStepIntegrationTest;
import com.engineeringwithspringboot.multistep.Race;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionMetadata;
import io.temporal.client.WorkflowOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.WorkerFactory;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * Episode 9: a workflow that lives as long as the customer does. Run against its own
 * Temporal dev server whose history limits are turned down (suggest Continue-As-New
 * at 100 events, terminate at 300) so months of orders fit in a few seconds. The
 * defaults are 4,096 / 51,200 events.
 */
@MultiStepIntegrationTest
public abstract class LoyaltyContractTest {

    static final int HISTORY_LIMIT = 300;

    @SuppressWarnings("resource")
    static final GenericContainer<?> LIMITED_TEMPORAL = new GenericContainer<>(DockerImageName.parse("temporalio/temporal:1.10.1"))
            .withCommand("server", "start-dev", "--ip", "0.0.0.0", "--headless",
                    "--dynamic-config-value", "limit.historyCount.error=" + HISTORY_LIMIT,
                    "--dynamic-config-value", "limit.historyCount.warn=150",
                    "--dynamic-config-value", "limit.historyCount.suggestContinueAsNew=100")
            .withExposedPorts(7233)
            .waitingFor(Wait.forLogMessage(".*Temporal Server:.*", 1));

    @Autowired
    LoyaltyActivitiesImpl activities;

    @Autowired
    LoyaltyAccounts accounts;

    private WorkflowServiceStubs service;
    private WorkflowClient client;
    private WorkerFactory workers;
    private String taskQueue;

    /** The loyalty workflow code under test. */
    protected abstract Class<? extends LoyaltyWorkflow> implementation();

    @BeforeAll
    static void startLimitedServer() {
        LIMITED_TEMPORAL.start();
    }

    @BeforeEach
    void startWorker() {
        service = WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                .setTarget(LIMITED_TEMPORAL.getHost() + ":" + LIMITED_TEMPORAL.getMappedPort(7233))
                .build());
        client = WorkflowClient.newInstance(service);
        taskQueue = "loyalty-" + UUID.randomUUID();
        workers = WorkerFactory.newInstance(client);
        var worker = workers.newWorker(taskQueue);
        worker.registerWorkflowImplementationTypes(implementation());
        worker.registerActivitiesImplementations(activities);
        workers.start();
    }

    @AfterEach
    void stopWorker() {
        workers.shutdownNow();
        workers.awaitTermination(10, TimeUnit.SECONDS);
        service.shutdownNow();
    }

    @Test
    void aHundredOrdersAtOnceAreAllCreditedAndTheWorkflowLivesOn() throws InterruptedException {
        var customer = "c-" + UUID.randomUUID();
        var workflowId = LoyaltyProgram.workflowId(customer);
        var first = client.newWorkflowStub(LoyaltyWorkflow.class,
                WorkflowOptions.newBuilder().setTaskQueue(taskQueue).setWorkflowId(workflowId).build());
        WorkflowClient.start(first::run, LoyaltyState.newMember(customer));

        // Orders 1..100 complete at the same moment: €1, €2, ... €100.
        var outcomes = Race.run(100, i -> {
            client.newWorkflowStub(LoyaltyWorkflow.class, workflowId).orderCompleted(i + 1, (i + 1) * 100L);
            return true;
        });
        long expectedPoints = LongStream.rangeClosed(1, 100).sum();

        // The end state, all of it: the tier is written by its own activity (changeTier), a workflow task after the
        // credit that crosses 5,000 points, and that credit is always one of the last few (the total is 5,050).
        // Reading the tier as soon as the points add up raced that activity.
        await().atMost(Duration.ofSeconds(45)).pollInterval(Duration.ofMillis(250)).untilAsserted(() -> {
            var account = accounts.get(customer);
            assertThat(account.points())
                    .as(() -> "points credited (signals rejected: %d; runs: %s)"
                            .formatted(Race.failures(outcomes), describeRuns(workflowId)))
                    .isEqualTo(expectedPoints);
            assertThat(account.ordersCredited()).as("orders credited").isEqualTo(100);
            assertThat(account.tier()).as("tier").isEqualTo(Tier.GOLD);
        });
        assertThat(Race.failures(outcomes)).as("signals rejected").isZero();

        // The run list comes from Temporal's visibility store, which can lag a moment behind.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            var runs = runs(workflowId);
            assertThat(runs).as("runs of %s", workflowId).noneMatch(r ->
                    r.getStatus() == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_TERMINATED);
            assertThat(runs).as("runs of %s", workflowId).anyMatch(r ->
                    r.getStatus() == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING);
            assertThat(runs).as("continued as new at least once").hasSizeGreaterThan(1);
            assertThat(runs).allSatisfy(r -> assertThat(historyLength(workflowId, r))
                    .as("events in run %s", r.getExecution().getRunId()).isLessThan(HISTORY_LIMIT));
        });
    }

    private List<WorkflowExecutionMetadata> runs(String workflowId) {
        return client.listExecutions("WorkflowId='" + workflowId + "'").toList();
    }

    /** e.g. "[TERMINATED after 312 events]" or "[RUNNING after 41 events, COMPLETED after 104 events]". */
    private String describeRuns(String workflowId) {
        try {
            return runs(workflowId).stream()
                    .map(r -> r.getStatus().name().replace("WORKFLOW_EXECUTION_STATUS_", "")
                            + " after " + historyLength(workflowId, r) + " events")
                    .toList()
                    .toString();
        } catch (RuntimeException e) {
            return "unavailable (" + e.getMessage() + ")";
        }
    }

    private long historyLength(String workflowId, WorkflowExecutionMetadata run) {
        return client.fetchHistory(workflowId, run.getExecution().getRunId()).getEvents().stream()
                .filter(e -> e.getEventType() != EventType.EVENT_TYPE_UNSPECIFIED)
                .count();
    }
}
