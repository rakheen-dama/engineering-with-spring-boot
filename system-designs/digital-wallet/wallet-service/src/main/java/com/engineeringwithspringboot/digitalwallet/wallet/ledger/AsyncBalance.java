package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.digitalwallet.wallet.account.Accounts;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 10, Modern Treasury's fix: lock only where a balance is checked. A leg on a hot account that needs no check
 * is written to the ledger now and queued in {@code pending_postings}; {@link BalanceApplier} adds the queue to the
 * cached balance in batches. Nobody waits for the hot row, at the price of a cached balance that lags by up to one
 * batch (the pending part is reported, and not spendable until applied).
 */
public class AsyncBalance implements HotAccountPolicy {

    @Override
    public Target target(JdbcClient db, Leg leg, Accounts.Meta account, boolean check) {
        return check ? new Target.OneRow(leg, account.id(), true) : new Target.Pending(leg, account.id());
    }
}
