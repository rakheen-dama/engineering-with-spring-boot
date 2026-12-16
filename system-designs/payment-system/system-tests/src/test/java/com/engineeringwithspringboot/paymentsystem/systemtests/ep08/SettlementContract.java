package com.engineeringwithspringboot.paymentsystem.systemtests.ep08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Crash;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Http;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/**
 * Episode 8: payment-service dies in the middle of a charge, after the network approved and before it recorded the
 * answer (or before it even asked). The transaction stays {@code pending}: no timeout, so no {@code unknown} and no
 * inquiry. After the network's day closes and reconciliation has run, our records agree with the network's.
 * {@code reconciliation.sources}: {@code inquiry-only} ❌ | {@code settlement-file}.
 */
abstract class SettlementContract extends SystemTest {

    private final Crash crash = new Crash();

    protected abstract String option();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.RECONCILIATION, "reconciliation.sources", option()).bean(Service.PAYMENTS, crash);
    }

    @Test
    void aChargeApprovedJustBeforeACrashEndsUpPaid() {
        var id = newIntent(6100);
        crash.afterNetwork();
        assertThat(api.charge(id, Cards.APPROVED).status()).as("payment-service died mid-request").isEqualTo(500);
        system.restart(Service.PAYMENTS);
        assertThat(network.charged(id)).as("the network approved it").isEqualTo(1);
        assertThat(api.status(id)).isEqualTo("processing");

        closeTheDay(id);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(api.status(id))
                .as("our status, after the day's reconciliation; the network approved").isEqualTo("succeeded"));
    }

    @Test
    void aChargeThatNeverReachedTheNetworkCanBePaidAgain() {
        var id = newIntent(6200);
        crash.beforeNetwork();
        assertThat(api.charge(id, Cards.APPROVED).status()).isEqualTo(500);
        system.restart(Service.PAYMENTS);
        assertThat(network.authorizations(id)).as("the network never heard of it").isEmpty();

        closeTheDay(id);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(api.status(id))
                .as("our status, after the day's reconciliation; nothing was charged").isEqualTo("requires_payment_method"));
        assertThat(api.charge(id, Cards.APPROVED).ok().path("status").asString()).isEqualTo("succeeded");
        assertThat(network.charged(id)).isEqualTo(1);
    }

    /**
     * The network's day is over (here: now) and reconciliation runs. First its copy must have the pending
     * transaction (the change stream's lag), and the transaction be older than the file's margin.
     */
    private void closeTheDay(String id) {
        var reconciliation = system.uri(Service.RECONCILIATION);
        await().atMost(Duration.ofSeconds(15)).until(() -> StreamSupport.stream(
                Http.get(reconciliation.resolve("/internal/history/" + id)).ok().spliterator(), false)
                .anyMatch(e -> "transaction".equals(e.path("entity").asString())));
        await().pollDelay(Duration.ofMillis(1500)).until(() -> true);           // past the 1 s margin
        Http.post(reconciliation.resolve("/internal/settlement/" + LocalDate.now(ZoneOffset.UTC)), Map.of()).ok();
    }
}
