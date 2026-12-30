package com.engineeringwithspringboot.uber.matching.lock;

import com.engineeringwithspringboot.uber.matching.step.RideClient;
import com.engineeringwithspringboot.uber.matching.step.RideClient.Hold;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * ❌ The driver's row says "has an offer" until somebody takes it back, and that somebody is a timer in this instance.
 * All instances agree now. But if this one is restarted within the ten seconds, nobody takes it back, and the driver
 * never hears of a ride again.
 */
public class StatusLock implements OfferLock, AutoCloseable {

    private final RideClient rides;
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("offer-timers").daemon().factory());

    public StatusLock(RideClient rides) {
        this.rides = rides;
    }

    @Override
    public boolean acquire(String driverId, UUID offerId, long windowMillis) {
        return true;                                  // ride-service decides, by the row
    }

    @Override
    public Hold hold() {
        return Hold.STATUS;
    }

    @Override
    public void offered(String driverId, UUID offerId, long windowMillis) {
        timers.schedule(() -> rides.release(offerId), windowMillis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        timers.shutdownNow();
    }
}
