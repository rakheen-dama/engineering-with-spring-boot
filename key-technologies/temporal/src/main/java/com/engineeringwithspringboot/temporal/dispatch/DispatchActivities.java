package com.engineeringwithspringboot.temporal.dispatch;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface DispatchActivities {

    /** Pushes the offer to the driver's phone. */
    void offer(String rideId, String city, String driverId);

    void assign(String rideId, String driverId);

    void noDriver(String rideId);
}
