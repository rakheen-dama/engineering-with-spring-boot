package com.engineeringwithspringboot.digitalwallet.funding.webhook;

import com.engineeringwithspringboot.digitalwallet.funding.topup.TopUp;

/** Episode 8: how a top-up's credit survives an event that arrives twice. */
public interface EventDedupe {

    /** Whether this event was handled before (then it is acknowledged and nothing else happens). */
    boolean handledBefore(String eventId);

    /** The wallet idempotency key for the credit this {@code charge.succeeded} leads to. */
    String creditKey(String eventId, TopUp topUp);

    void handled(String eventId, String type, String objectId);
}
