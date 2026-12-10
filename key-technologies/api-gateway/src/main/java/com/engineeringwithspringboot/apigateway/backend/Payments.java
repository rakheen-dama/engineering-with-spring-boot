package com.engineeringwithspringboot.apigateway.backend;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * The payments stand-in. {@code POST /payments} charges the card (the backend records it) and answers 201;
 * {@code GET /payments/{id}} reads a payment.
 *
 * <p>Explicit fault knobs, for episode 6 (and curl, through {@code /backends}):
 * {@link #failNextChargeAfterCharging()} charges the card and then answers 503 (the service crashed while
 * writing the receipt), {@link #stallNextCharge()} charges and then holds the reply until
 * {@link #releaseStalled()} (the gateway's read timeout fires first), and {@link #failNextReads(int)}
 * answers the next reads with 503.
 */
public final class Payments implements Function<Received, Reply> {

    private static final long MAX_STALL_SECONDS = 30;

    private final Echo echo = new Echo("payments");
    private final AtomicReference<CountDownLatch> stall = new AtomicReference<>();
    private final AtomicInteger failReads = new AtomicInteger();
    private final AtomicInteger failChargesAfterCharging = new AtomicInteger();

    public void failNextChargeAfterCharging() {
        failChargesAfterCharging.set(1);
    }

    public void stallNextCharge() {
        stall.set(new CountDownLatch(1));
    }

    public void failNextReads(int count) {
        failReads.set(count);
    }

    public void resetFaults() {
        failReads.set(0);
        failChargesAfterCharging.set(0);
        releaseStalled();
    }

    public void releaseStalled() {
        var latch = stall.getAndSet(null);
        if (latch != null) latch.countDown();
    }

    @Override
    public Reply apply(Received request) {
        if (request.method().equals("POST")) {
            var latch = stall.getAndSet(null);   // only the next charge stalls
            if (latch != null) await(latch);     // the charge is already recorded: only the reply is late
            if (failChargesAfterCharging.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                return Reply.json(503, "{\"error\":\"charged, but the receipt could not be written\"}");
            }
            return echo.apply(request);
        }
        if (failReads.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            return Reply.json(503, "{\"error\":\"payments is restarting\"}");
        }
        return echo.apply(request);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(MAX_STALL_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
