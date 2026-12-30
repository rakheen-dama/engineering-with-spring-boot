package com.engineeringwithspringboot.uber.ride.handoff;

import com.engineeringwithspringboot.uber.ride.publish.Outbox;

/** The request is a row in the ride's own transaction, so there is one if and only if there is a ride. */
public class OutboxHandoff implements Handoff {

    private final Outbox outbox;
    private final String topic;

    public OutboxHandoff(Outbox outbox, String topic) {
        this.outbox = outbox;
        this.topic = topic;
    }

    @Override
    public void requested(RideRequested ride) {
        outbox.add(topic, ride.rideId().toString(), ride);
    }

    @Override
    public void committed(RideRequested ride) {
    }
}
