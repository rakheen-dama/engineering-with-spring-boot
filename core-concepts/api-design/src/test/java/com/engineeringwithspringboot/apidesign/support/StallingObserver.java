package com.engineeringwithspringboot.apidesign.support;

import com.engineeringwithspringboot.apidesign.booking.Booking;
import com.engineeringwithspringboot.apidesign.booking.BookingObserver;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Test-only seam for episode 5: once armed, the next booking reply is held after its transaction has committed,
 * until the test releases it, so the client times out on a request that worked.
 */
public class StallingObserver implements BookingObserver {

    private final AtomicReference<CountDownLatch> armed = new AtomicReference<>();

    /** Holds the next reply until the returned latch is counted down (at most 10 s). */
    public CountDownLatch holdNextReply() {
        var release = new CountDownLatch(1);
        armed.set(release);
        return release;
    }

    @Override
    public void committed(Booking booking) {
        var release = armed.getAndSet(null);
        if (release == null) return;
        try {
            release.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
