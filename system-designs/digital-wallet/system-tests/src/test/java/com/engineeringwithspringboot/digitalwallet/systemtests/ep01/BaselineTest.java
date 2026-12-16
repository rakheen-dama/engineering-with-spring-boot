package com.engineeringwithspringboot.digitalwallet.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Api;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Http;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Episode 1: the high-level design working end to end. Money comes in by a top-up (charged by the network, credited
 * when its webhook confirms it), moves by a P2P transfer, and leaves by a cash-out (held, paid out, settled). Every
 * user hears of it, and the books add up: the ledger balances, and it agrees with the network.
 */
class BaselineTest extends SystemTest {

    @Test
    void topUpTransferAndCashOut() {
        var alice = api.openAccount("alice");
        var bob = api.openAccount("bob");

        api.fund(alice, 10_000);
        var transfer = api.transfer(alice, bob, 3_000);
        assertThat(transfer.status()).as("%s", transfer).isEqualTo(201);
        assertThat(api.balance(alice)).isEqualTo(7_000);
        assertThat(api.balance(bob)).isEqualTo(3_000);

        var cashOut = api.cashOut(bob, 2_000, UUID.randomUUID().toString());
        assertThat(cashOut.status()).as("%s", cashOut).isEqualTo(202);
        var id = cashOut.json().path("id").asString();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> api.cashOutStatus(id).path("status").asString(), "PAID"::equals);
        assertThat(api.balance(bob)).isEqualTo(1_000);

        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
            assertThat(api.notifications(alice).size()).as("alice: top-up, transfer out").isEqualTo(2);
            assertThat(api.notifications(bob).size()).as("bob: transfer in, cash-out").isEqualTo(2);
        });
        books.assertLedgerAddsUp();
        books.assertAgreesWithNetwork();
    }

    @Test
    void anAccountOpensWithJustAUserId() {
        var userId = "frank-" + UUID.randomUUID();
        var opened = Http.post(system.uri(Service.GATEWAY).resolve("/accounts"), Map.of(), Map.of("userId", userId));
        assertThat(opened.status()).as("%s", opened).isEqualTo(201);
        var again = Http.post(system.uri(Service.GATEWAY).resolve("/accounts"), Map.of(), Map.of("userId", userId));
        assertThat(again.status()).as("the same user again: %s", again).isEqualTo(200);
        assertThat(again.json().path("id").asString()).isEqualTo(opened.json().path("id").asString());
    }

    @Test
    void aDeclinedTopUpCreditsNothing() {
        var carol = api.openAccount("carol");
        var topUp = api.topUp(carol, 5_000, Api.DECLINED_CARD, UUID.randomUUID().toString()).ok();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> api.topUpStatus(topUp.path("id").asString()).path("status").asString(), "FAILED"::equals);
        assertThat(api.balance(carol)).isZero();
        books.assertAgreesWithNetwork();
    }

    @Test
    void aTransferBeyondTheBalanceIsRefused() {
        var dave = api.openAccount("dave");
        var erin = api.openAccount("erin");
        api.fund(dave, 1_000);
        var transfer = api.transfer(dave, erin, 1_001);
        assertThat(transfer.status()).as("%s", transfer).isEqualTo(422);
        assertThat(transfer.json().path("error").path("type").asString()).isEqualTo("insufficient_funds");
        assertThat(api.balance(dave)).isEqualTo(1_000);
        books.assertLedgerAddsUp();
    }
}
