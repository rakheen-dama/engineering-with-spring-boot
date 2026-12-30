package com.engineeringwithspringboot.uber.matching.lock;

import com.engineeringwithspringboot.uber.matching.step.RideClient.Hold;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** ❌ A map in this instance. The other instance has a map of its own, and nothing in it about this driver. */
public class MemoryLock implements OfferLock, AutoCloseable {

    private final ConcurrentHashMap<String, UUID> locked = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("offer-timers").daemon().factory());

    @Override
    public boolean acquire(String driverId, UUID offerId, long windowMillis) {
        var holder = locked.putIfAbsent(driverId, offerId);
        if (holder == null) {
            timers.schedule(() -> locked.remove(driverId, offerId), windowMillis, TimeUnit.MILLISECONDS);
        }
        return holder == null || holder.equals(offerId);
    }

    @Override
    public Hold hold() {
        return Hold.NONE;
    }

    @Override
    public void ended(String driverId, UUID offerId) {
        locked.remove(driverId, offerId);
    }

    @Override
    public void close() {
        timers.shutdownNow();
    }
}
