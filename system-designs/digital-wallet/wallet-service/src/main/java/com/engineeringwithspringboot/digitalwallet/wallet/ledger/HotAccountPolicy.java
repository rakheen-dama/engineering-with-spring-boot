package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.digitalwallet.wallet.account.Accounts;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 10: where a leg on a hot account lands. A leg on any other account always lands on the account's own row.
 * {@code check} says whether the leg is a debit that must not overdraw the account; only those need to see (and so
 * lock) its whole balance.
 */
public interface HotAccountPolicy {

    Target target(JdbcClient db, Leg leg, Accounts.Meta account, boolean check);
}
