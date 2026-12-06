package com.engineeringwithspringboot.multistep.loyalty;

import static org.assertj.core.api.Assertions.assertThat;

import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/**
 * Episode 9: a year with no orders wipes the balance. A durable timer inside a workflow
 * that never ends, run in the time-skipping test server: 366 days take milliseconds.
 */
class PointsExpiryTimeSkippingTest {

    /** Keeps the balance in memory; records what the workflow asked for. */
    static class InMemoryLoyalty implements LoyaltyActivities {

        final List<String> calls = new CopyOnWriteArrayList<>();
        long points;

        @Override
        public long award(String customerId, long orderId, long amountCents) {
            calls.add("award:" + orderId);
            return points += Tier.pointsFor(amountCents);
        }

        @Override
        public void changeTier(String customerId, Tier tier) {
            calls.add("tier:" + tier);
        }

        @Override
        public void expirePoints(String customerId) {
            calls.add("expire");
            points = 0;
        }
    }

    @Test
    void aYearWithoutOrdersExpiresThePoints() {
        var env = TestWorkflowEnvironment.newInstance();
        try {
            var loyalty = new InMemoryLoyalty();
            var worker = env.newWorker("loyalty");
            worker.registerWorkflowImplementationTypes(LoyaltyWorkflowImpl.class);
            worker.registerActivitiesImplementations(loyalty);
            env.start();

            var workflow = env.getWorkflowClient().newWorkflowStub(LoyaltyWorkflow.class,
                    WorkflowOptions.newBuilder().setTaskQueue("loyalty").setWorkflowId("loyalty-ada").build());
            WorkflowClient.start(workflow::run, LoyaltyState.newMember("ada"));
            workflow.orderCompleted(1, 1_200_00);                           // €1,200: SILVER

            long started = System.nanoTime();
            env.sleep(Duration.ofDays(200));
            assertThat(loyalty.calls).containsExactly("award:1", "tier:SILVER");

            env.sleep(Duration.ofDays(166));                                // 366 days since the order
            var realTime = Duration.ofNanos(System.nanoTime() - started);

            assertThat(loyalty.calls).containsExactly("award:1", "tier:SILVER", "expire");
            assertThat(loyalty.points).isZero();
            assertThat(realTime).isLessThan(Duration.ofSeconds(10));
        } finally {
            env.close();
        }
    }
}
