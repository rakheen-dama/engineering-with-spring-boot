package com.engineeringwithspringboot.webhooks.systemtests.support;

import com.engineeringwithspringboot.webhooks.delivery.pipeline.AttemptHook;
import com.engineeringwithspringboot.webhooks.delivery.pipeline.Claimed;
import com.engineeringwithspringboot.webhooks.delivery.pipeline.Outcome;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Episode 7's seam in delivery-service: once armed, the worker dies after the next 2xx, before the outcome is
 * recorded. The receiver has the webhook; the delivery stays in flight until its lease expires, and then another
 * worker sends it again.
 */
public final class CrashAfterResponse implements AttemptHook {

    private final AtomicBoolean armed = new AtomicBoolean();

    public void arm() {
        armed.set(true);
    }

    @Override
    public void afterResponse(Claimed delivery, Outcome outcome) {
        if (outcome.succeeded() && armed.compareAndSet(true, false)) {
            throw new IllegalStateException("simulated crash after a 2xx for delivery " + delivery.id());
        }
    }
}
