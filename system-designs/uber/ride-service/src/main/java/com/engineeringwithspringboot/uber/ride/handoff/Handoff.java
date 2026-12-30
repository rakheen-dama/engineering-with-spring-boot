package com.engineeringwithspringboot.uber.ride.handoff;

/** Episode 6: how a new ride gets to matching-service. */
public interface Handoff {

    /** Inside the ride's database transaction. */
    void requested(RideRequested ride);

    /** After it committed. */
    void committed(RideRequested ride);
}
