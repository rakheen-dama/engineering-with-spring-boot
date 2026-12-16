package com.engineeringwithspringboot.digitalwallet.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Concurrently;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Service;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/**
 * Episode 9: a cash-out is a saga (hold the money, pay it out, settle or give it back) and no money is created or
 * lost on the way. A payout whose reply is lost is settled by what the network did; money being cashed out can't
 * also be spent; a failed payout gives the money back. For the user: what they hold plus what the network paid out
 * to them is what they put in. Payouts settle after 3 s here, after funding-service's 2 s timeout.
 */
abstract class CashOutContract extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.NETWORK, "network.settle-delay", "3s");
    }

    @Test
    void aPayoutWithNoAnswerIsSettledByWhatTheNetworkDid() {
        var user = api.openAccount("no-answer");
        api.fund(user, 5_000);
        network.faults(Map.of("lostReplies", 1));
        var cashOut = api.cashOut(user, 2_000, UUID.randomUUID().toString());
        var id = cashOut.json().path("id").asString();

        awaitSettled(id);
        assertThat(api.balance(user) + paidOut(id))
                .as("balance %s + paid out %s; the cash-out is %s", api.balance(user), paidOut(id), api.cashOutStatus(id))
                .isEqualTo(5_000);
        books.assertAgreesWithNetwork();
        books.assertLedgerAddsUp();
    }

    @Test
    void moneyBeingCashedOutCannotAlsoBeSpent() throws Exception {
        var user = api.openAccount("double-spend");
        var friend = api.openAccount("friend");
        api.fund(user, 5_000);

        var hold = seams.hold("CASH_OUT_FIRST_STEP_DONE");
        String id;
        try {
            var cashOut = Concurrently.start(1, i -> api.cashOut(user, 5_000, UUID.randomUUID().toString()));
            await().atMost(Duration.ofSeconds(10)).until(() -> hold.held() >= 1);
            api.transfer(user, friend, 5_000);
            seams.release("CASH_OUT_FIRST_STEP_DONE");
            id = cashOut.getFirst().get(15, TimeUnit.SECONDS).json().path("id").asString();
        } finally {
            seams.release("CASH_OUT_FIRST_STEP_DONE");
        }

        awaitSettled(id);
        assertThat(api.balance(user) + api.balance(friend) + paidOut(id))
                .as("user %s + friend %s + paid out %s; the cash-out is %s", api.balance(user), api.balance(friend),
                        paidOut(id), api.cashOutStatus(id))
                .isEqualTo(5_000);
        books.assertAgreesWithNetwork();
    }

    @Test
    void aCashOutInterruptedAfterItsFirstStepIsFinishedByTheClientsRetry() {
        var user = api.openAccount("interrupted");
        api.fund(user, 5_000);
        var key = UUID.randomUUID().toString();

        seams.crash("CASH_OUT_FIRST_STEP_DONE");
        var crashed = api.cashOut(user, 2_000, key);
        var retry = api.cashOut(user, 2_000, key);
        var id = retry.json().path("id").asString();

        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> api.cashOutStatus(id).path("status").asString(), "PAID"::equals);
        assertThat(api.balance(user) + paidOut(id)).as("after %s, then %s", crashed, retry).isEqualTo(5_000);
        books.assertAgreesWithNetwork();
    }

    @Test
    void aFailedPayoutGivesTheMoneyBack() {
        var user = api.openAccount("failed-payout");
        api.fund(user, 5_000);
        network.faults(Map.of("failPayouts", 1));
        var id = api.cashOut(user, 2_000, UUID.randomUUID().toString()).json().path("id").asString();

        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> api.cashOutStatus(id).path("status").asString(), "FAILED"::equals);
        assertThat(api.balance(user)).isEqualTo(5_000);
        books.assertAgreesWithNetwork();
        books.assertLedgerAddsUp();
    }

    /** The network has settled the payout, and funding-service has acknowledged the event that says so. */
    private void awaitSettled(String payoutId) {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100))
                .until(() -> network.totals().path("processing").asLong() == 0);
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100))
                .until(() -> network.deliveredFor(payoutId) >= 1);
    }

    private long paidOut(String payoutId) {
        return StreamSupport.stream(network.payouts(payoutId).spliterator(), false)
                .filter(p -> p.path("status").asString().equals("paid"))
                .mapToLong(p -> p.path("amount").asLong()).sum();
    }
}
