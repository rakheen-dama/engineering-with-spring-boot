package com.engineeringwithspringboot.digitalwallet.systemtests.ep08;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;

/** The credit is keyed by the top-up it pays for: one credit, whatever the events. */
class ChargeIdDedupeTest extends WebhookDedupeContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.webhooks", "charge-id");
    }
}
