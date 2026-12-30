package com.engineeringwithspringboot.uber.matching.lock;

import com.engineeringwithspringboot.uber.matching.step.RideClient.Hold;
import java.util.UUID;

/**
 * Nothing to do here: ride-service takes the driver's row until a time, in the transaction that writes the offer. When
 * the time has passed the row is free, without anybody freeing it. No second store, and the driver's yes is decided by
 * the same row.
 */
public class LeaseLock implements OfferLock {

    @Override
    public boolean acquire(String driverId, UUID offerId, long windowMillis) {
        return true;
    }

    @Override
    public Hold hold() {
        return Hold.LEASE;
    }
}
