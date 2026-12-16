package com.engineeringwithspringboot.digitalwallet.systemtests.ep09;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ Pay out, then debit: the money can be spent meanwhile, and an unanswered payout is never held at all. */
@Tag("known-broken")
class PayoutFirstTest extends CashOutContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.cash-out", "payout-first");
    }
}
