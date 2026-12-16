package com.engineeringwithspringboot.digitalwallet.systemtests.ep07;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ Credited when the network accepts the charge: a later decline leaves money in the wallet that never came in. */
@Tag("known-broken")
class CreditOnAcceptTest extends TopUpCreditContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.credit", "on-accept");
    }
}
