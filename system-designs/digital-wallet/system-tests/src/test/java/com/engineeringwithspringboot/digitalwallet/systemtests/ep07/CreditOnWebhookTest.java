package com.engineeringwithspringboot.digitalwallet.systemtests.ep07;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** Credited on charge.succeeded only. */
class CreditOnWebhookTest extends TopUpCreditContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.credit", "on-webhook");
    }
}
