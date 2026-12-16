package com.engineeringwithspringboot.digitalwallet.systemtests.ep08;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/** ❌ The source's dedupe by event id: one change sent as two events (Stripe says it happens) credits twice. */
@Tag("known-broken")
class EventIdDedupeTest extends WebhookDedupeContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        super.configure(system);
        system.set(Service.FUNDING, "funding.webhooks", "event-id");
    }
}
