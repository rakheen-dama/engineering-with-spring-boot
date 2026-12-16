package com.engineeringwithspringboot.digitalwallet.funding.reconcile;

import com.engineeringwithspringboot.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.digitalwallet.funding.FundingProperties.Reconcile;
import com.engineeringwithspringboot.digitalwallet.funding.cashout.CashOuts;
import com.engineeringwithspringboot.digitalwallet.funding.cashout.Payout;
import com.engineeringwithspringboot.digitalwallet.funding.cashout.Payouts;
import com.engineeringwithspringboot.digitalwallet.funding.clients.NetworkClient;
import com.engineeringwithspringboot.digitalwallet.funding.topup.TopUp;
import com.engineeringwithspringboot.digitalwallet.funding.topup.TopUps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Episode 8b: don't wait for a webhook forever. Every top-up still PENDING, and every payout SENT or UNKNOWN, after
 * {@code reconcile-after} is looked up at the network by its reference (our id): settled ones are finished exactly
 * as their webhook would have (the same wallet keys, so a webhook that turns up later changes nothing). A payout the
 * network has never heard of is sent again under its own key; one that never got that far (REQUESTED or HELD after a
 * crash) has its flow run again. {@code off} ❌ leaves them waiting.
 */
@Component
class Reconciler {

    private static final Logger log = LoggerFactory.getLogger(Reconciler.class);

    private final FundingProperties properties;
    private final JdbcClient db;
    private final NetworkClient network;
    private final TopUps topUps;
    private final Payouts payouts;
    private final CashOuts cashOuts;

    Reconciler(FundingProperties properties, JdbcClient db, NetworkClient network, TopUps topUps, Payouts payouts,
               CashOuts cashOuts) {
        this.cashOuts = cashOuts;
        this.properties = properties;
        this.db = db;
        this.network = network;
        this.topUps = topUps;
        this.payouts = payouts;
    }

    @Scheduled(fixedDelayString = "${funding.reconcile-interval}")
    void reconcile() {
        if (properties.reconcile() == Reconcile.OFF) {
            return;
        }
        // Least recently looked at first, each marked as looked at: top-ups that can't be settled yet (the network
        // never heard of them) don't keep later ones from their turn.
        var stale = db.sql("""
                UPDATE top_ups SET updated_at = now()
                WHERE id IN (SELECT id FROM top_ups WHERE status = 'PENDING'
                             AND updated_at < now() - make_interval(secs => :seconds) ORDER BY updated_at LIMIT 100)
                RETURNING *""")
                .param("seconds", properties.reconcileAfter().toMillis() / 1000.0).query(TopUp.class).list();
        for (var topUp : stale) {
            try {
                topUp(topUp);
            } catch (RuntimeException e) {
                log.warn("reconciling top-up {} failed; next run", topUp.id(), e);
            }
        }
        for (var payout : payouts.open(properties.reconcileAfter())) {
            try {
                payout(payout);
            } catch (RuntimeException e) {
                log.warn("reconciling payout {} failed; next run", payout.id(), e);
            }
        }
    }

    private void topUp(TopUp topUp) {
        var charge = topUp.chargeId() != null
                ? network.charge(topUp.chargeId())
                : network.chargesFor(topUp.id().toString()).stream().findFirst();
        if (charge.isEmpty()) {
            return;                 // the network never got it; the client's retry (same key) will send it
        }
        topUps.adoptCharge(topUp, charge.get().id());
        switch (charge.get().status()) {
            case "succeeded" -> topUps.credit(topUp);
            case "failed" -> topUps.fail(topUp);
            default -> { }          // still processing
        }
    }

    private void payout(Payout payout) {
        if (Payouts.UNSENT.contains(payout.status())) {
            cashOuts.resume(payout);           // never reached the network: run the flow again, under its keys
            return;
        }
        var found = network.payoutsFor(payout.id().toString()).stream().findFirst();
        if (found.isEmpty()) {
            if (payout.status().equals("UNKNOWN")) {
                var sent = network.payout(payout.id().toString(), payout.amount(), payout.bankAccount(), payout.id().toString());
                payouts.sent(payout.id(), sent.id());
            }
            return;
        }
        switch (found.get().status()) {
            case "paid" -> payouts.settle(payout);
            case "failed" -> payouts.reverse(payout);
            default -> { }
        }
    }

}
