package com.engineeringwithspringboot.multistep.support;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * An explicit, documented demo knob (see CLAUDE.md). Tests use it to make one
 * order's process "crash" at a named moment, or to make a fake service misbehave
 * for one order. Does nothing unless armed.
 */
@Component
public class FailureInjector {

    /** When, relative to one action, the process dies. */
    public enum Moment {
        /** The outside world changed (card charged, email sent), but we have not written it down. */
        SIDE_EFFECT_DONE,
        /** We wrote down that the step finished, and died before starting the next one. */
        STEP_RECORDED
    }

    private record Crash(long orderId, Action action, Moment moment) {
    }

    private final Set<Crash> crashes = ConcurrentHashMap.newKeySet();
    private final Map<Long, AtomicInteger> shippingOutages = new ConcurrentHashMap<>();
    private final Map<Long, AtomicInteger> refundOutages = new ConcurrentHashMap<>();
    private final Set<Long> shippingRefusals = ConcurrentHashMap.newKeySet();

    // ── crashes ─────────────────────────────────────────────────────────

    public void crashOnce(long orderId, Action action, Moment moment) {
        crashes.add(new Crash(orderId, action, moment));
    }

    public void maybeCrash(long orderId, Action action, Moment moment) {
        if (crashes.remove(new Crash(orderId, action, moment))) {
            throw new SimulatedCrashException(orderId, action, moment);
        }
    }

    // ── misbehaving services ────────────────────────────────────────────

    /** The shipping service is down for the next {@code times} calls about this order. */
    public void shippingDown(long orderId, int times) {
        shippingOutages.put(orderId, new AtomicInteger(times));
    }

    /** The shipping service refuses this order for good (say, an address it can't ship to). */
    public void refuseShipping(long orderId) {
        shippingRefusals.add(orderId);
    }

    /** The payment gateway fails the next {@code times} refunds for this order. */
    public void refundsFail(long orderId, int times) {
        refundOutages.put(orderId, new AtomicInteger(times));
    }

    public boolean shippingIsDown(long orderId) {
        return takeOne(shippingOutages, orderId);
    }

    public boolean shippingRefuses(long orderId) {
        return shippingRefusals.contains(orderId);
    }

    public boolean refundFails(long orderId) {
        return takeOne(refundOutages, orderId);
    }

    public void reset() {
        crashes.clear();
        shippingOutages.clear();
        refundOutages.clear();
        shippingRefusals.clear();
    }

    private static boolean takeOne(Map<Long, AtomicInteger> outages, long orderId) {
        var remaining = outages.get(orderId);
        return remaining != null && remaining.getAndUpdate(n -> Math.max(0, n - 1)) > 0;
    }
}
