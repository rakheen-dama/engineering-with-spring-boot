package com.engineeringwithspringboot.uber.matching.engine;

import com.engineeringwithspringboot.uber.matching.RideRequest;
import java.util.UUID;

/**
 * Episode 7: runs the searches. Between two steps of one lie up to ten seconds of waiting for a person, and the
 * engines differ in who remembers, meanwhile, what was going on.
 */
public interface Engine {

    /** Takes the ride over and returns. Asked twice for the same ride, there is still one search. */
    void start(RideRequest ride);

    /** A driver said no: go on, if that offer is still the current one. */
    void declined(UUID rideId, UUID offerId);

    /** The ride has a driver, or its rider has given up. */
    void closed(UUID rideId);
}
