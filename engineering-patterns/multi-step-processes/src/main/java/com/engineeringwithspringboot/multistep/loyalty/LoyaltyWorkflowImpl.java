package com.engineeringwithspringboot.multistep.loyalty;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInit;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Episode 9, fixed with Continue-As-New. When Temporal says the history is getting
 * long ({@code isContinueAsNewSuggested}), the workflow waits for any signal handler
 * still running, then starts a fresh run of itself with an empty history, seeded with
 * a small snapshot: balance, tier, and any orders not yet credited. Same workflow id,
 * so signals keep finding it.
 *
 * <p>Two rules make that safe:
 * <ul>
 *   <li>Signal handlers only queue. The work happens in the main loop, so the queue
 *       is a complete list of what still has to be done.</li>
 *   <li>Continue-As-New happens in the main loop, never in a handler.</li>
 * </ul>
 */
public class LoyaltyWorkflowImpl implements LoyaltyWorkflow {

    private static final Duration POINTS_EXPIRE_AFTER = Duration.ofDays(365);

    private final LoyaltyActivities loyalty = Workflow.newActivityStub(LoyaltyActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofSeconds(30))
                    .setRetryOptions(RetryOptions.newBuilder().setMaximumInterval(Duration.ofSeconds(5)).build())
                    .build());

    private final Deque<LoyaltyState.CompletedOrder> queue = new ArrayDeque<>();
    private final String customerId;
    private final int run;
    private long points;
    private Tier tier;

    /** Runs before any signal handler, so signals arriving with the start see the carried-over state. */
    @WorkflowInit
    public LoyaltyWorkflowImpl(LoyaltyState state) {
        this.customerId = state.customerId();
        this.points = state.points();
        this.tier = state.tier();
        this.run = state.run();
        this.queue.addAll(state.pending());
    }

    @Override
    public void run(LoyaltyState state) {
        while (true) {
            boolean woken = Workflow.await(POINTS_EXPIRE_AFTER,
                    () -> !queue.isEmpty() || Workflow.getInfo().isContinueAsNewSuggested());
            if (!woken) {
                loyalty.expirePoints(customerId);       // a durable timer: a year of silence
                points = 0;
                tier = Tier.BRONZE;
                continue;
            }
            if (Workflow.getInfo().isContinueAsNewSuggested()) {
                Workflow.await(Workflow::isEveryHandlerFinished);
                Workflow.continueAsNew(new LoyaltyState(customerId, points, tier, run + 1, List.copyOf(queue)));
            }
            var order = queue.poll();
            points = loyalty.award(customerId, order.orderId(), order.amountCents());
            if (Tier.forPoints(points) != tier) {
                tier = Tier.forPoints(points);
                loyalty.changeTier(customerId, tier);
            }
        }
    }

    @Override
    public void orderCompleted(long orderId, long amountCents) {
        queue.add(new LoyaltyState.CompletedOrder(orderId, amountCents));   // queue only; the loop does the work
    }
}
