package com.engineeringwithspringboot.digitalwallet.systemtests.ep07b;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ Every try is a new charge to the network: a lost reply, then a retry, charges the card twice. */
@Tag("known-broken")
class PerAttemptKeyTest extends NetworkKeyContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.network-key", "per-attempt");
    }
}
