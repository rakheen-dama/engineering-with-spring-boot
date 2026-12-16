package com.engineeringwithspringboot.digitalwallet.funding.cashout;

import com.engineeringwithspringboot.digitalwallet.funding.FundingHooks.Point;
import com.engineeringwithspringboot.digitalwallet.funding.Hooks;
import com.engineeringwithspringboot.digitalwallet.funding.clients.NetworkClient;

/**
 * Episode 9's first ❌ option: send the money, then take it from the wallet. Between the two the user can still spend
 * it (a P2P transfer): the hold then fails for lack of funds, and the bank has paid out money the user no longer has.
 * The source's point: debit first, the side of the risk you control.
 */
public class PayoutFirst implements CashOutFlow {

    private final Payouts payouts;
    private final NetworkClient network;
    private final Hooks hooks;

    public PayoutFirst(Payouts payouts, NetworkClient network, Hooks hooks) {
        this.payouts = payouts;
        this.network = network;
        this.hooks = hooks;
    }

    @Override
    public void run(Payout p) {
        var sent = network.payout(p.id().toString(), p.amount(), p.bankAccount(), p.id().toString());
        hooks.at(Point.CASH_OUT_FIRST_STEP_DONE, p.id());
        if (payouts.hold(p)) {
            payouts.sent(p.id(), sent.id());
        }
    }
}
