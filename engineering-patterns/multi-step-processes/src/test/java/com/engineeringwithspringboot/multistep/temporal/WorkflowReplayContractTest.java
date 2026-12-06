package com.engineeringwithspringboot.multistep.temporal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import io.temporal.api.enums.v1.EventType;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.common.WorkflowExecutionHistory;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.testing.WorkflowReplayer;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 8: 10,000 orders are mid-flight when we deploy new workflow code. Each of
 * them will be replayed against the new code the next time it wakes up. The new code
 * must make the same decisions their histories recorded, or Temporal halts them.
 *
 * <p>We record a real in-flight history with the old code (waiting for the warehouse),
 * then replay it against the new code. Same tool Temporal recommends for CI.
 */
abstract class WorkflowReplayContractTest {

    /** The workflow code we are about to deploy. */
    protected abstract Class<? extends OrderWorkflow> newCode();

    @Test
    void anOrderStartedOnTheOldCodeReplaysOnTheNewCode() throws Exception {
        var history = recordHistoryFromOldCode(false);

        assertThatCode(() -> WorkflowReplayer.replayWorkflowExecution(history, newCode()))
                .doesNotThrowAnyException();
    }

    /** A finished order goes past every change point, including episode 9's loyalty step. */
    @Test
    void anOrderCompletedOnTheOldCodeReplaysOnTheNewCode() throws Exception {
        var history = recordHistoryFromOldCode(true);

        assertThatCode(() -> WorkflowReplayer.replayWorkflowExecution(history, newCode()))
                .doesNotThrowAnyException();
    }

    private static WorkflowExecutionHistory recordHistoryFromOldCode(boolean runToCompletion) {
        var env = TestWorkflowEnvironment.newInstance();
        try {
            var worker = env.newWorker("orders");
            worker.registerWorkflowImplementationTypes(OrderWorkflowV1.class);
            worker.registerActivitiesImplementations(new RecordingActivities());
            env.start();

            var client = env.getWorkflowClient();
            var workflow = client.newWorkflowStub(OrderWorkflow.class,
                    WorkflowOptions.newBuilder().setTaskQueue("orders").setWorkflowId("order-42").build());
            WorkflowClient.start(workflow::fulfil, new FulfilmentInput(42, true, Duration.ofDays(2).toMillis()));

            // Charged, reserved, labelled, now waiting on the warehouse (a timer is running).
            await().atMost(Duration.ofSeconds(10)).until(() -> client.fetchHistory("order-42").getEvents().stream()
                    .anyMatch(e -> e.getEventType() == EventType.EVENT_TYPE_TIMER_STARTED));
            if (runToCompletion) {
                workflow.picked();
                assertThat(WorkflowStub.fromTyped(workflow).getResult(OrderStatus.class)).isEqualTo(OrderStatus.COMPLETED);
            }
            return client.fetchHistory("order-42");
        } finally {
            env.close();
        }
    }
}
