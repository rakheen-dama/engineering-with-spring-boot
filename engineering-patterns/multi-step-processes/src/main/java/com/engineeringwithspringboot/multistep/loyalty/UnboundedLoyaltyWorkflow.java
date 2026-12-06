package com.engineeringwithspringboot.multistep.loyalty;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInit;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Episode 9, the obvious version: a loop that runs forever. It is correct, and
 * every order it handles adds events to one ever-growing history (the signal, a
 * workflow task, the activity, a timer). Temporal caps a history's length and size.
 * Past the cap the server terminates the workflow, and every signal still waiting
 * in it is lost.
 *
 * <p>Not registered on the app's worker; the episode's test runs it against a
 * Temporal server with the limits turned down.
 */
public class UnboundedLoyaltyWorkflow implements LoyaltyWorkflow {

    private static final Duration POINTS_EXPIRE_AFTER = Duration.ofDays(365);

    private final LoyaltyActivities loyalty = Workflow.newActivityStub(LoyaltyActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofSeconds(30))
                    .setRetryOptions(RetryOptions.newBuilder().setMaximumInterval(Duration.ofSeconds(5)).build())
                    .build());

    private final Deque<LoyaltyState.CompletedOrder> queue = new ArrayDeque<>();
    private final String customerId;
    private Tier tier;

    @WorkflowInit
    public UnboundedLoyaltyWorkflow(LoyaltyState state) {
        this.customerId = state.customerId();
        this.tier = state.tier();
        this.queue.addAll(state.pending());
    }

    @Override
    public void run(LoyaltyState state) {
        while (true) {
            boolean ordered = Workflow.await(POINTS_EXPIRE_AFTER, () -> !queue.isEmpty());
            if (!ordered) {
                loyalty.expirePoints(customerId);
                tier = Tier.BRONZE;
                continue;
            }
            var order = queue.poll();
            long points = loyalty.award(customerId, order.orderId(), order.amountCents());
            if (Tier.forPoints(points) != tier) {
                tier = Tier.forPoints(points);
                loyalty.changeTier(customerId, tier);
            }
        }
    }

    @Override
    public void orderCompleted(long orderId, long amountCents) {
        queue.add(new LoyaltyState.CompletedOrder(orderId, amountCents));
    }
}
