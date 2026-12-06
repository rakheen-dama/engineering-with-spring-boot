package com.engineeringwithspringboot.multistep.dbos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import dev.dbos.transact.DBOS;
import dev.dbos.transact.StartWorkflowOptions;
import dev.dbos.transact.config.DBOSConfig;
import dev.dbos.transact.workflow.WorkflowHandle;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Episode 10's version of episode 8. An order is waiting for the warehouse on the old
 * code when we deploy new code: the process stops, a new one launches with the same
 * executor id and recovers the order by running the new code against the old order's
 * saved steps. The step names have to line up, or DBOS fails the workflow.
 *
 * <p>No Spring here: plain DBOS instances on their own Postgres, so we control exactly
 * which code each "deploy" runs.
 */
abstract class DbosVersioningContractTest {

    @SuppressWarnings("resource")
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

    private final List<DBOS> running = new ArrayList<>();
    private final String executorId = "deploy-test-" + UUID.randomUUID();

    /** The workflow code we are about to deploy. */
    protected abstract BiFunction<DBOS, DbosOrderSteps, DbosOrderWorkflow> newCode();

    @BeforeAll
    static void startPostgres() {
        POSTGRES.start();
    }

    @AfterEach
    void shutDown() {
        running.forEach(DBOS::shutdown);
    }

    @Test
    void anOrderInFlightOnTheOldCodeFinishesOnTheNewCode() {
        var workflowId = "order-" + UUID.randomUUID();
        var oldSteps = new RecordingDbosSteps();
        var oldDeploy = deploy(DbosOrderWorkflowV1::new, oldSteps);
        oldDeploy.dbos().startWorkflow(() -> oldDeploy.workflow().fulfil(42, true, Duration.ofMinutes(5).toMillis()),
                new StartWorkflowOptions(workflowId));
        // Wait until DBOS has *saved* the last step, not merely run it.
        await().atMost(Duration.ofSeconds(10)).until(() -> oldDeploy.dbos().listWorkflowSteps(workflowId).stream()
                .anyMatch(step -> step.functionName().equals("markAwaitingPick")));
        undeploy(oldDeploy);                                       // charged, reserved, labelled; waiting

        var newSteps = new RecordingDbosSteps();
        var newDeploy = deploy(newCode(), newSteps);               // launch() recovers the order on the new code
        newDeploy.dbos().send(workflowId, "picked", DbosOrderWorkflow.PICKED);

        WorkflowHandle<OrderStatus, RuntimeException> order = newDeploy.dbos().retrieveWorkflow(workflowId);
        assertThat(order.getResult()).isEqualTo(OrderStatus.COMPLETED);
        assertThat(newSteps.calls)
                .as("the new code ran only what was left, and no fraud check for an order that predates it")
                .containsExactly("sendConfirmation", "finish:COMPLETED");
    }

    @Test
    void aNewOrderOnTheNewCodeGetsTheFraudCheck() {
        var steps = new RecordingDbosSteps();
        var newDeploy = deploy(newCode(), steps);

        WorkflowHandle<OrderStatus, RuntimeException> order = newDeploy.dbos().startWorkflow(
                () -> newDeploy.workflow().fulfil(43, false, 0), new StartWorkflowOptions("order-" + UUID.randomUUID()));

        assertThat(order.getResult()).isEqualTo(OrderStatus.COMPLETED);
        assertThat(steps.calls).containsSubsequence("charge", "screenForFraud", "reserve");
    }

    private record Deploy(DBOS dbos, DbosOrderWorkflow workflow) {
    }

    private Deploy deploy(BiFunction<DBOS, DbosOrderSteps, DbosOrderWorkflow> code, DbosOrderSteps steps) {
        var dbos = new DBOS(DBOSConfig.defaults("multi-step-processes")
                .withDatabaseUrl(POSTGRES.getJdbcUrl())
                .withDbUser(POSTGRES.getUsername())
                .withDbPassword(POSTGRES.getPassword())
                .withExecutorId(executorId)
                .withEnablePatching());
        var workflow = dbos.registerProxy(DbosOrderWorkflow.class, code.apply(dbos, steps));
        dbos.launch();
        running.add(dbos);
        return new Deploy(dbos, workflow);
    }

    private void undeploy(Deploy deploy) {
        deploy.dbos().shutdown();
        running.remove(deploy.dbos());
    }
}
