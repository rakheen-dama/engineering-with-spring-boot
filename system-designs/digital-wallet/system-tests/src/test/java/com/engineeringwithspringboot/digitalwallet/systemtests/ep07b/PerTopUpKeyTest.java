package com.engineeringwithspringboot.digitalwallet.systemtests.ep07b;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** The top-up's id is the network's key: every retry is answered with the first charge. */
class PerTopUpKeyTest extends NetworkKeyContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.network-key", "per-top-up");
    }
}
