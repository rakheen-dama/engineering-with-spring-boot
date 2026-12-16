package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.digitalwallet.wallet.account.Accounts;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 10's ❌ option: a hot account is an account like any other. Every transfer into the merchant locks the
 * merchant's one row, so they all queue for it, one commit at a time.
 */
public class LockedHotAccount implements HotAccountPolicy {

    @Override
    public Target target(JdbcClient db, Leg leg, Accounts.Meta account, boolean check) {
        return new Target.OneRow(leg, account.id(), check);
    }
}
