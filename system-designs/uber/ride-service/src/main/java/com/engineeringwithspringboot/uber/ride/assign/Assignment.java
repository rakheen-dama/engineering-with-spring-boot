package com.engineeringwithspringboot.uber.ride.assign;

import java.util.UUID;

/** Episode 5b: who gets the ride, when a yes comes late, twice, or at the same moment as a cancellation. */
public interface Assignment {

    /** Returns if the ride is the driver's now, and throws {@code Refused} if it isn't. */
    void accept(UUID rideId, UUID offerId, String driverId);

    /** Returns if the search is cancelled, and throws {@code Refused} if a driver has it already. */
    void cancel(UUID rideId);
}
