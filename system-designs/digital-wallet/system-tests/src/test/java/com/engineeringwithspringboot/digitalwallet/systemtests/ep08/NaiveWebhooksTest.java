package com.engineeringwithspringboot.digitalwallet.systemtests.ep08;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ Every delivery credits: a redelivered event credits twice. */
@Tag("known-broken")
class NaiveWebhooksTest extends WebhookDedupeContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.webhooks", "naive");
    }
}
