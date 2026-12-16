package com.engineeringwithspringboot.digitalwallet.funding.webhook;

import com.engineeringwithspringboot.digitalwallet.funding.topup.TopUp;
import java.util.UUID;

/**
 * Episode 8's first ❌ option: every delivery is new. Webhooks are delivered at least once, so a delivery the network
 * didn't see acknowledged (or simply sent twice) credits the wallet again.
 */
public class NaiveEvents implements EventDedupe {

    @Override
    public boolean handledBefore(String eventId) {
        return false;
    }

    @Override
    public String creditKey(String eventId, TopUp topUp) {
        return "delivery:" + UUID.randomUUID();
    }

    @Override
    public void handled(String eventId, String type, String objectId) {
    }
}
