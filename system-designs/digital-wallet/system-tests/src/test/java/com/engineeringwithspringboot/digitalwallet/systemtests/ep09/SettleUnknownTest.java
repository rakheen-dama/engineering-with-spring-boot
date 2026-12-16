package com.engineeringwithspringboot.digitalwallet.systemtests.ep09;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** Held first; no answer is UNKNOWN, settled by the network's word. */
class SettleUnknownTest extends CashOutContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.cash-out", "settle-unknown");
    }
}
