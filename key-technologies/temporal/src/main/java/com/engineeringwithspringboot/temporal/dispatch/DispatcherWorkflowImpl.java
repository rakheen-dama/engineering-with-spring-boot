package com.engineeringwithspringboot.temporal.dispatch;

import io.temporal.workflow.Workflow;
import java.util.ArrayDeque;
import java.util.Queue;

/**
 * ❌ A single dispatcher for the whole city. It looks tidy (one place sees every ride), but one
 * workflow execution lives on one history shard and runs one workflow task at a time: every
 * request in the city queues behind the offer in progress, and every ride adds to one history
 * that never ends until Temporal's history limit stops it.
 */
public class DispatcherWorkflowImpl implements DispatcherWorkflow {

    private final OfferRound round = new OfferRound();
    private final Queue<RideRequest> waiting = new ArrayDeque<>();

    @Override
    public void run(String city) {
        while (true) {
            Workflow.await(() -> !waiting.isEmpty());
            round.dispatch(waiting.poll());
        }
    }

    @Override
    public void requestRide(RideRequest ride) {
        waiting.add(ride);
    }

    @Override
    public void validateRespond(DriverAnswer answer) {
        round.validate(answer);
    }

    @Override
    public void respond(DriverAnswer answer) {
        round.answer(answer);
    }
}
