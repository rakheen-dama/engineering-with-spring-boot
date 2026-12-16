package com.engineeringwithspringboot.digitalwallet.funding.webhook;

import com.engineeringwithspringboot.digitalwallet.funding.topup.TopUp;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 8's fix, following Stripe's advice: what must happen once is keyed by the object it is about, not by the
 * event that told us. The credit's wallet key is the top-up's ({@code top-up:<id>}), the same key every path that
 * credits it uses (the webhook, the reconciler, episode 7's on-accept). However many events, ids or paths: one credit.
 * Event ids are still recorded, to skip a plain redelivery early.
 */
public class ChargeIdDedupe implements EventDedupe {

    private final EventIdDedupe events;

    public ChargeIdDedupe(JdbcClient db) {
        this.events = new EventIdDedupe(db);
    }

    @Override
    public boolean handledBefore(String eventId) {
        return events.handledBefore(eventId);
    }

    @Override
    public String creditKey(String eventId, TopUp topUp) {
        return "top-up:" + topUp.id();
    }

    @Override
    public void handled(String eventId, String type, String objectId) {
        events.handled(eventId, type, objectId);
    }
}
