package com.engineeringwithspringboot.digitalwallet.funding;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param credit     episode 7: {@code on-accept} ❌ | {@code on-webhook}
 * @param networkKey episode 7b: {@code per-attempt} ❌ | {@code per-top-up}
 * @param webhooks   episode 8: {@code naive} ❌ | {@code event-id} ❌ | {@code charge-id}
 * @param reconcile  episode 8b: {@code off} ❌ | {@code poll}
 * @param cashOut    episode 9: {@code payout-first} ❌ | {@code compensate-on-timeout} ❌ | {@code settle-unknown}
 */
@ConfigurationProperties("funding")
public record FundingProperties(Credit credit, NetworkKey networkKey, Webhooks webhooks, Reconcile reconcile,
                                CashOut cashOut, Duration reconcileAfter, Duration reconcileInterval,
                                String webhookSecret, Duration signatureTolerance, Client wallet, Client network) {

    public enum Credit { ON_ACCEPT, ON_WEBHOOK }

    public enum NetworkKey { PER_ATTEMPT, PER_TOP_UP }

    public enum Webhooks { NAIVE, EVENT_ID, CHARGE_ID }

    public enum Reconcile { OFF, POLL }

    public enum CashOut { PAYOUT_FIRST, COMPENSATE_ON_TIMEOUT, SETTLE_UNKNOWN }

    /** A service this one calls: its address, how long one call may take, and how many tries it gets. */
    public record Client(URI url, Duration timeout, int attempts) {
    }
}
