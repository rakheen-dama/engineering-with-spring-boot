package com.engineeringwithspringboot.paymentsystem.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Http;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.NetworkAdmin.Fault;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * Episode 5: the network slows down. payment-service has 5 database connections; the network holds 5 charges. While
 * they wait, merchants checking a payment's status must still get an answer: a slow partner may slow down charges,
 * not everything else. {@code payments.network-call}: {@code in-transaction} ❌ | {@code record-then-call}.
 */
abstract class SlowNetworkContract extends SystemTest {

    private static final int POOL = 5;

    protected abstract String option();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PAYMENTS, "payments.network-call", option())
                .set(Service.PAYMENTS, "spring.datasource.hikari.maximum-pool-size", POOL)
                .set(Service.PAYMENTS, "spring.datasource.hikari.connection-timeout", 1000)
                // The held charges must outlast the reads below without anyone timing out.
                .set(Service.VAULT, "vault.network.timeout", "20s")
                .set(Service.PAYMENTS, "payments.vault.timeout", "25s");
    }

    @Test
    void statusReadsAreAnsweredWhileTheNetworkHoldsCharges() throws Exception {
        var unrelated = newIntent(999);
        var held = new ArrayList<String>();
        for (int i = 0; i < POOL; i++) {
            held.add(newIntent(1000 + i));
        }
        network.fault(Fault.HOLD, POOL);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var charges = new ArrayList<Future<Http.Response>>();
            for (var id : held) {
                charges.add(pool.submit(() -> api.charge(id, Cards.APPROVED)));
            }
            await().atMost(Duration.ofSeconds(10)).until(network::held, n -> n == POOL);

            int failed = 0;
            var statuses = new ArrayList<Integer>();
            for (int i = 0; i < 10; i++) {
                var read = api.intentResponse(unrelated);
                statuses.add(read.status());
                if (read.status() != 200) {
                    failed++;
                }
            }
            network.release();
            for (var charge : charges) {
                assertThat(charge.get().ok().path("status").asString()).isEqualTo("succeeded");
            }

            assertThat(failed).as("status reads that failed while %d charges waited on the network: %s", POOL, statuses)
                    .isZero();
        } finally {
            network.release();
        }
    }
}
