package com.engineeringwithspringboot.digitalwallet.systemtests.ep09;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ No answer taken as "failed": the money comes back, and the network pays it out too. */
@Tag("known-broken")
class CompensateOnTimeoutTest extends CashOutContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.cash-out", "compensate-on-timeout");
    }
}
