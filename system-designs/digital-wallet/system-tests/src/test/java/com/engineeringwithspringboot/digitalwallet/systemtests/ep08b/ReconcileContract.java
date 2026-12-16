package com.engineeringwithspringboot.digitalwallet.systemtests.ep08b;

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
 * Episode 8b: a webhook that never comes. The network charges the card and never tells: the top-up is credited
 * anyway, within seconds (funding-service looks it up after 1 s in the tests). And when a held-back webhook turns up
 * after that, it credits nothing more.
 */
abstract class ReconcileContract extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
    }

    @Test
    void aTopUpWhoseWebhookNeverCameIsCredited() {
        var account = api.openAccount("dropped");
        network.faults(Map.of("dropEvents", 1));
        var id = api.topUp(account, 5_000, Api.CARD, UUID.randomUUID().toString()).ok().path("id").asString();

        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100))
                .until(() -> api.topUpStatus(id).path("status").asString(), "CREDITED"::equals);
        assertThat(api.balance(account)).isEqualTo(5_000);
        books.assertAgreesWithNetwork();
    }

    @Test
    void aLateWebhookAfterReconcilingCreditsNothingMore() {
        var account = api.openAccount("late");
        network.faults(Map.of("holdEvents", 1));
        var id = api.topUp(account, 5_000, Api.CARD, UUID.randomUUID().toString()).ok().path("id").asString();

        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100))
                .until(() -> api.topUpStatus(id).path("status").asString(), "CREDITED"::equals);
        network.releaseHeldEvents();
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100))
                .until(() -> network.deliveredFor(id) >= 1);
        assertThat(api.balance(account)).isEqualTo(5_000);
        books.assertAgreesWithNetwork();
    }
}
