package com.engineeringwithspringboot.uber.matching.lock;

import com.engineeringwithspringboot.uber.matching.step.RideClient.Hold;
import java.util.UUID;

/**
 * Episode 5: a driver is asked about one ride at a time, whichever instance asks. The lock ends with the answer or with
 * the window, and it must end even if the instance that took it doesn't live to see that.
 */
public interface OfferLock {

    /** False if the driver is somebody else's now. Asked again for the same offer, the answer is the same. */
    boolean acquire(String driverId, UUID offerId, long windowMillis);

    /** What ride-service should do about it when it writes the offer down. */
    Hold hold();

    /** The offer is out. */
    default void offered(String driverId, UUID offerId, long windowMillis) {
    }

    /** The driver has answered, the rider has cancelled, or the offer never went out. */
    default void ended(String driverId, UUID offerId) {
    }
}
