package com.engineeringwithspringboot.uber.matching.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.TemporalException;
import io.temporal.workflow.Async;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Waits for the window, chooses for everybody at once, answers them, and ends when nobody came meanwhile. A rider who
 * joins just as it ends isn't lost: Temporal doesn't let a workflow complete while it has a signal it hasn't seen.
 */
public class BatchWorkflowImpl implements BatchWorkflow {

    /** Choosing is cubic in the riders; the rest of a crowd is the next round, straight away. */
    private static final int MOST = 100;

    private final List<Rider> waiting = new ArrayList<>();

    @Override
    public void run(String idPrefix, long windowMillis, List<Rider> leftOver) {
        waiting.addAll(0, leftOver);
        // Drivers chosen by the round just before this one: their offers aren't written down yet. Anybody else's state
        // ride-service knows better than a memory here could.
        var justChosen = new ArrayList<String>();
        do {
            // Every rider adds a few events to this workflow's history, and Temporal ends a workflow with more than
            // 51,200. On a busy evening the region's batch hands over to a new run of itself long before that.
            if (Workflow.getInfo().isContinueAsNewSuggested()) {
                Workflow.continueAsNew(idPrefix, windowMillis, List.copyOf(waiting));
            }
            if (waiting.size() < MOST) {
                Workflow.sleep(Duration.ofMillis(windowMillis));
                justChosen.clear();
            }
            var riders = List.copyOf(waiting.subList(0, Math.min(MOST, waiting.size())));
            waiting.subList(0, riders.size()).clear();
            var drivers = choose(riders, justChosen);
            var answers = new ArrayList<Promise<Void>>();
            for (int i = 0; i < riders.size(); i++) {
                var rider = riders.get(i);
                var driver = drivers.get(i);
                answers.add(Async.procedure(() -> answer(idPrefix, rider, driver)));
            }
            Promise.allOf(answers).get();
            drivers.stream().filter(driver -> driver != null && !driver.equals(FAILED)).forEach(justChosen::add);
        } while (!waiting.isEmpty());
    }

    private static List<String> choose(List<Rider> riders, List<String> justChosen) {
        try {
            return Workflow.newActivityStub(MatchActivities.class, ActivityOptions.newBuilder()
                            .setStartToCloseTimeout(Duration.ofSeconds(5))
                            .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build()).build())
                    .pair(riders, List.copyOf(justChosen));
        } catch (ActivityFailure e) {
            return Collections.nCopies(riders.size(), FAILED);      // they go on, each for themselves
        }
    }

    private static void answer(String idPrefix, Rider rider, String driver) {
        try {
            Workflow.newExternalWorkflowStub(MatchWorkflow.class, idPrefix + "-ride-" + rider.ride().rideId())
                    .chosen(rider.round(), driver);
        } catch (TemporalException e) {
            // The rider has cancelled: their workflow has ended. (That comes as an ApplicationFailure, NOT_FOUND, not as
            // the SDK's SignalExternalWorkflowException.) Nobody else in this batch must notice.
        }
    }

    /** The activity that sends this may do so twice. */
    @Override
    public void join(Rider rider) {
        waiting.removeIf(before -> before.round().equals(rider.round()));
        waiting.add(rider);
    }
}
