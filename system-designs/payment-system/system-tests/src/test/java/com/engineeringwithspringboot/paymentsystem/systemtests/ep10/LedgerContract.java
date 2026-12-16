package com.engineeringwithspringboot.paymentsystem.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.ConsumerGroups;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Http;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.NetworkAdmin.Fault;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/**
 * Episode 10: the ledger. The merchant's balance is exactly what its charges added, however often the change stream
 * delivers them; and money that is stuck between us and the network (approved and never settled, or settled for a
 * charge we called failed) shows up without anyone comparing records by hand. {@code reconciliation.ledger}:
 * {@code balance-table} ❌ | {@code double-entry}. Timeouts are recorded as failures here ({@code fail}, episode 7's
 * ❌) to make one of those stuck charges on purpose.
 */
abstract class LedgerContract extends SystemTest {

    protected abstract String option();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.RECONCILIATION, "reconciliation.ledger", option())
                .set(Service.RECONCILIATION, "reconciliation.sources", "settlement-file")
                .set(Service.PAYMENTS, "payments.on-timeout", "fail");
    }

    @Test
    void theBalanceIsWhatTheChargesAddedHoweverOftenTheyAreDelivered() throws Exception {
        long before = api.balance("usd");
        long added = 0;
        for (int i = 1; i <= 5; i++) {
            var id = newIntent(100L * i);
            assertThat(api.charge(id, Cards.APPROVED).ok().path("status").asString()).isEqualTo("succeeded");
            added += 100L * i;
        }
        long expected = before + added;
        await().atMost(Duration.ofSeconds(15)).until(() -> api.balance("usd") == expected);

        // The change stream is delivered at least once: rewind reconciliation-service to the start and let it read
        // everything again.
        var topics = List.of(system.topic("payment_intents"), system.topic("transactions"));
        system.stop(Service.RECONCILIATION);
        ConsumerGroups.rewind(system.reconciliationGroup(), topics);
        system.start(Service.RECONCILIATION);
        ConsumerGroups.awaitCaughtUp(system.reconciliationGroup(), topics, Duration.ofSeconds(30));

        assertThat(api.balance("usd")).as("the balance after every change was delivered a second time")
                .isEqualTo(expected);
    }

    @Test
    void moneyStuckBetweenUsAndTheNetworkShowsInTheClearingAccount() {
        var settled = charge(newIntent(1100));
        var neverPaid = charge(newIntent(1200));
        network.omitFromSettlement(neverPaid);
        var lostId = newIntent(1300);
        network.fault(Fault.LOST_RESPONSE, 1);
        var lost = api.charge(lostId, Cards.APPROVED).ok();
        assertThat(lost.path("status").asString()).as("the lost answer, recorded as a failure").isEqualTo("failed");
        assertThat(network.charged(lostId)).as("but the network approved it").isEqualTo(1);

        closeTheDay(List.of(settled, neverPaid, lost.path("id").asString()));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(clearing())
                .as("transactions whose clearing account isn't zero")
                .containsEntry(neverPaid + ":usd", 1200L)
                .containsEntry(lost.path("id").asString() + ":usd", -1300L)
                .doesNotContainKey(settled + ":usd"));
    }

    private String charge(String intentId) {
        var tx = api.charge(intentId, Cards.APPROVED).ok();
        assertThat(tx.path("status").asString()).isEqualTo("succeeded");
        return tx.path("id").asString();
    }

    /**
     * reconciliation-service has read each transaction's final status (so a succeeded one's charge is posted), they
     * are past the margin, and the day's settlement runs.
     */
    private void closeTheDay(List<String> transactions) {
        var reconciliation = system.uri(Service.RECONCILIATION);
        await().atMost(Duration.ofSeconds(15)).until(() -> transactions.stream().allMatch(tx -> StreamSupport.stream(
                Http.get(reconciliation.resolve("/internal/history/" + intentOf(tx))).ok().spliterator(), false)
                .anyMatch(e -> tx.equals(e.path("entityId").asString())
                        && List.of("succeeded", "failed").contains(e.path("status").asString()))));
        await().pollDelay(Duration.ofMillis(1500)).until(() -> true);           // past the 1 s margin
        Http.post(reconciliation.resolve("/internal/settlement/" + LocalDate.now(ZoneOffset.UTC)), Map.of()).ok();
    }

    private String intentOf(String transactionId) {
        return Http.get(system.uri(Service.PAYMENTS).resolve("/internal/transactions/" + transactionId)).ok()
                .path("paymentIntent").asString();
    }

    /** Open items by {@code reference:currency}. */
    private Map<String, Long> clearing() {
        var open = new HashMap<String, Long>();
        var items = Http.get(system.uri(Service.RECONCILIATION).resolve("/internal/ledger/clearing")).ok();
        StreamSupport.stream(items.spliterator(), false)
                .forEach(i -> open.put(i.path("reference").asString() + ":" + i.path("currency").asString(),
                        i.path("amount").asLong()));
        return open;
    }
}
