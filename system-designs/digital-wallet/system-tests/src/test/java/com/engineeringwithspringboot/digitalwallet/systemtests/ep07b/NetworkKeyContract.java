package com.engineeringwithspringboot.digitalwallet.systemtests.ep07b;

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
 * Episode 7b: a top-up charges the card once, whatever happens to the replies. The network's reply to the charge is
 * lost (funding-service times out and retries); or funding-service "crashes" after the network answered and before it
 * recorded the answer, and the client retries with its key. Either way: one charge at the network, one credit.
 */
abstract class NetworkKeyContract extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
    }

    @Test
    void aLostReplyAndARetryChargeTheCardOnce() {
        var account = api.openAccount("lost-reply");
        network.faults(Map.of("lostReplies", 1));
        var topUp = api.topUp(account, 5_000, Api.CARD, UUID.randomUUID().toString()).ok();

        assertChargedOnceAndCredited(account, topUp.path("id").asString());
    }

    @Test
    void aCrashBeforeTheChargeIsRecordedThenTheClientsRetryChargeTheCardOnce() {
        var account = api.openAccount("crash");
        var key = UUID.randomUUID().toString();
        seams.crash("AFTER_CHARGE_CALL");
        var crashed = api.topUp(account, 5_000, Api.CARD, key);
        assertThat(crashed.status()).as("%s", crashed).isEqualTo(500);
        var retry = api.topUp(account, 5_000, Api.CARD, key).ok();

        assertChargedOnceAndCredited(account, retry.path("id").asString());
    }

    private void assertChargedOnceAndCredited(String account, String topUpId) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> api.topUpStatus(topUpId).path("status").asString(), "CREDITED"::equals);
        books.assertAgreesWithNetwork();
        assertThat(network.charges(topUpId).size()).as("charges for one top-up: %s", network.charges(topUpId)).isEqualTo(1);
        assertThat(api.balance(account)).isEqualTo(5_000);
    }
}
