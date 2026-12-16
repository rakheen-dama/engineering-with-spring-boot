package com.engineeringwithspringboot.paymentsystem.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/**
 * ❌ A running balance, {@code available = available + amount}: a change delivered again adds again, and with no
 * account for the network's side, nothing can show a charge it never paid.
 */
@Tag("known-broken")
class BalanceTableTest extends LedgerContract {

    @Override
    protected String option() {
        return "balance-table";
    }
}
