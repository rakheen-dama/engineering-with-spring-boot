package com.engineeringwithspringboot.digitalwallet.systemtests.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import tools.jackson.databind.JsonNode;

/**
 * The checks every contract ends with: the wallet's ledger adds up (wallet-service's reconciliation report), and it
 * agrees with the payment network about what came in and what went out.
 */
public final class Books {

    private final SystemUnderTest system;
    private final NetworkAdmin network;

    public Books(SystemUnderTest system, NetworkAdmin network) {
        this.system = system;
        this.network = network;
    }

    public JsonNode ledger() {
        return Http.get(system.uri(Service.WALLET).resolve("/internal/ledger/check")).ok();
    }

    /** Double entry holds: every transaction sums to zero, every cached balance matches its entries. */
    public void assertLedgerAddsUp() {
        var report = ledger();
        assertThat(report.path("unbalancedTransactions").asLong())
                .as("transactions whose entries don't sum to zero: %s", report).isZero();
        assertThat(report.path("driftedAccounts").size())
                .as("accounts whose cached balance isn't the sum of their entries: %s", report).isZero();
        assertThat(report.path("sumOfBalances").asLong() + report.path("pending").asLong())
                .as("all balances together: %s", report).isZero();
    }

    /** Once the network has settled everything: what it charged came in, what it paid out went out. */
    public void assertAgreesWithNetwork() {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100))
                .until(() -> network.totals().path("processing").asLong() == 0);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
            var report = ledger();
            var totals = network.totals();
            assertThat(report.path("fundedFromNetwork").asLong())
                    .as("money the wallet credited for top-ups vs money the network charged (%s / %s)", report, totals)
                    .isEqualTo(totals.path("charged").asLong());
            assertThat(report.path("paidOut").asLong())
                    .as("money the wallet paid out vs money the network paid out (%s / %s)", report, totals)
                    .isEqualTo(totals.path("paidOut").asLong());
        });
    }
}
