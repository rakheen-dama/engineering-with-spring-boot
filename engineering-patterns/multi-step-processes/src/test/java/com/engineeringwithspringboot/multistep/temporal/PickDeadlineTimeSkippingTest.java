package com.engineeringwithspringboot.multistep.temporal;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.multistep.order.OrderStatus;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 7: a 30-day wait for the warehouse, run in Temporal's in-process test
 * server, which skips time whenever every workflow is just waiting on a timer.
 */
class PickDeadlineTimeSkippingTest {

    @Test
    void aThirtyDayPickDeadlinePassesInAFewMillisecondsAndCancelsTheOrder() {
        var env = TestWorkflowEnvironment.newInstance();
        try {
            var activities = new RecordingActivities();
            var worker = env.newWorker("orders");
            worker.registerWorkflowImplementationTypes(OrderWorkflowImpl.class);
            worker.registerActivitiesImplementations(activities);
            env.start();

            var workflow = env.getWorkflowClient().newWorkflowStub(OrderWorkflow.class,
                    WorkflowOptions.newBuilder().setTaskQueue("orders").setWorkflowId("order-1").build());

            long started = System.nanoTime();
            var outcome = workflow.fulfil(new FulfilmentInput(1, true, Duration.ofDays(30).toMillis()));
            var realTime = Duration.ofNanos(System.nanoTime() - started);

            assertThat(outcome).isEqualTo(OrderStatus.COMPENSATED);
            assertThat(activities.calls).containsExactly(
                    "charge", "screenForFraud", "reserve", "createLabel", "markAwaitingPick",
                    "voidLabel", "release", "refund", "finish:COMPENSATED");
            assertThat(realTime).isLessThan(Duration.ofSeconds(10));
        } finally {
            env.close();
        }
    }
}
