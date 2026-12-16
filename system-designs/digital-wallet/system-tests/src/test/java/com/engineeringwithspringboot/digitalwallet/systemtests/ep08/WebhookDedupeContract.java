package com.engineeringwithspringboot.digitalwallet.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Api;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Episode 8: webhooks arrive at least once. The network delivers one event twice, and sends one charge's success as
 * two separate events (different ids), which Stripe's docs say can happen. The wallet is credited once either way,
 * and agrees with the network.
 */
abstract class WebhookDedupeContract extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
    }

    @Test
    void aRedeliveredEventCreditsOnce() {
        assertCreditedOnce("redelivered", Map.of("duplicateEvents", 1));
    }

    @Test
    void oneChargeSentAsTwoEventsCreditsOnce() {
        assertCreditedOnce("two-events", Map.of("duplicateAsNewEvent", 1));
    }

    private void assertCreditedOnce(String user, Map<String, Integer> fault) {
        var account = api.openAccount(user);
        network.faults(fault);
        var id = api.topUp(account, 5_000, Api.CARD, UUID.randomUUID().toString()).ok().path("id").asString();

        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> network.deliveredFor(id) >= 2);
        assertThat(api.balance(account)).as("credits for one top-up of 5,000").isEqualTo(5_000);
        books.assertAgreesWithNetwork();
    }
}
