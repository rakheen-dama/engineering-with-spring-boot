package com.engineeringwithspringboot.digitalwallet.funding.cashout;

import com.engineeringwithspringboot.digitalwallet.funding.FundingHooks.Point;
import com.engineeringwithspringboot.digitalwallet.funding.Hooks;
import com.engineeringwithspringboot.digitalwallet.funding.clients.NetworkClient;
import org.springframework.web.client.RestClientException;

/**
 * Episode 9's fix: hold the money in the wallet ({@code sys:in-transit}), then ask the network to pay it. A payout
 * call with no answer leaves the payout UNKNOWN, with the money still held: only the network's word settles it, by
 * {@code payout.paid} / {@code payout.failed}, or by the reconciler asking for the payout by its reference. The
 * compensating step (give the money back) runs only on a definite failure.
 */
public class SettleUnknown implements CashOutFlow {

    private final Payouts payouts;
    private final NetworkClient network;
    private final Hooks hooks;

    public SettleUnknown(Payouts payouts, NetworkClient network, Hooks hooks) {
        this.payouts = payouts;
        this.network = network;
        this.hooks = hooks;
    }

    @Override
    public void run(Payout p) {
        if (!payouts.hold(p)) {
            return;
        }
        payouts.move(p.id(), java.util.Set.of("REQUESTED"), "HELD");
        hooks.at(Point.CASH_OUT_FIRST_STEP_DONE, p.id());
        try {
            var sent = network.payout(p.id().toString(), p.amount(), p.bankAccount(), p.id().toString());
            payouts.sent(p.id(), sent.id());
        } catch (RestClientException e) {
            payouts.move(p.id(), java.util.Set.of("HELD"), "UNKNOWN");
        }
    }
}
