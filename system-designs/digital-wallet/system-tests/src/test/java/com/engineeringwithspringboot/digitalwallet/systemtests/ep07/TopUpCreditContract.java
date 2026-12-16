package com.engineeringwithspringboot.digitalwallet.systemtests.ep07;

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
 * Episode 7: money enters the wallet only once the network confirms it. A charge the network accepts and then
 * declines (the card's bank said no after all) credits nothing; a confirmed one credits once. The wallet and the
 * network agree on what came in.
 */
abstract class TopUpCreditContract extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
    }

    @Test
    void aChargeDeclinedAfterAcceptanceCreditsNothing() {
        var account = api.openAccount("declined");
        network.faults(Map.of("declineAfterAccept", 1));
        var topUp = api.topUp(account, 5_000, Api.CARD, UUID.randomUUID().toString()).ok();
        var id = topUp.path("id").asString();

        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> network.charges(id).path(0).path("status").asString(), "failed"::equals);
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100))
                .until(() -> network.deliveredFor(id) >= 1);
        assertThat(api.balance(account)).as("the top-up is %s", api.topUpStatus(id)).isZero();
        books.assertAgreesWithNetwork();
    }

    @Test
    void aConfirmedChargeIsCreditedOnce() {
        var account = api.openAccount("confirmed");
        api.fund(account, 5_000);
        books.assertAgreesWithNetwork();
        assertThat(api.balance(account)).isEqualTo(5_000);
    }
}
