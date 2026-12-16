package com.engineeringwithspringboot.paymentsystem.systemtests.ep04;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Gate;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Http;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemUnderTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * Episode 4: a merchant's server retries a charge whose response it didn't get, or a customer clicks Pay twice. One
 * purchase is charged once, and a retry gets the first request's result. The gate holds every request after it read
 * the intent until both have, which is the race a double click can hit. {@code payments.idempotency}:
 * {@code check-then-act} ❌ | {@code key}.
 */
abstract class RetryContract extends SystemTest {

    private final Gate gate = new Gate();

    protected abstract String option();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PAYMENTS, "payments.idempotency", option()).bean(Service.PAYMENTS, gate);
    }

    @Test
    void aRetrySentWhileTheFirstRunsChargesOnce() throws Exception {
        var id = newIntent(2499);
        var key = UUID.randomUUID().toString();

        var responses = together(2, () -> api.charge(id, Cards.APPROVED, key));

        assertThat(network.charged(id)).as("approvals for one purchase; responses %s", responses).isEqualTo(1);
    }

    @Test
    void aDoubleClickWithoutAKeyChargesOnce() throws Exception {
        var id = newIntent(1999);

        var responses = together(2, () -> api.charge(id, Cards.APPROVED));

        assertThat(network.charged(id)).as("approvals for one purchase; responses %s", responses).isEqualTo(1);
        assertThat(api.status(id)).isEqualTo("succeeded");
    }

    @Test
    void aRetryAfterTheFirstFinishedGetsTheFirstResult() {
        var id = newIntent(1299);
        var key = UUID.randomUUID().toString();
        var first = api.charge(id, Cards.APPROVED, key).ok();

        var retry = api.charge(id, Cards.APPROVED, key);

        assertThat(retry.status()).as(retry.text()).isEqualTo(201);
        assertThat(retry.json().path("id").asString()).isEqualTo(first.path("id").asString());
        assertThat(retry.json().path("status").asString()).isEqualTo("succeeded");
        assertThat(network.charged(id)).isEqualTo(1);
    }

    /** The checkout page resends an attempt whose response it lost: the shop must answer with the first result. */
    @Test
    void aPaymentResentFromTheCheckoutGetsTheFirstResult() {
        var session = shop.checkout();
        var intent = session.path("paymentIntent").asString();
        var token = browser.tokenize(session.path("publishableKey").asString(), Cards.APPROVED, true);
        var key = UUID.randomUUID().toString();
        var first = shop.payWithToken(intent, token, key).ok();

        var resent = shop.payWithToken(intent, token, key);

        assertThat(resent.status()).as(resent.text()).isEqualTo(200);
        assertThat(resent.json().path("id").asString()).isEqualTo(first.path("id").asString());
        assertThat(network.charged(intent)).isEqualTo(1);
    }

    @Test
    void aKeyUsedForAnotherRequestIsRefused() {
        var key = UUID.randomUUID().toString();
        var paid = newIntent(500);
        api.charge(paid, Cards.APPROVED, key).ok();
        var other = newIntent(800);

        var reused = api.charge(other, Cards.APPROVED, key);

        assertThat(reused.status()).as(reused.text()).isEqualTo(422);
        assertThat(network.authorizations(other)).isEmpty();
    }

    /** Sends {@code n} requests at once (released together), with the gate holding each until all have read. */
    private List<Http.Response> together(int n, java.util.concurrent.Callable<Http.Response> request) throws Exception {
        gate.arm(n);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<Http.Response>>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return request.call();
                }));
            }
            start.countDown();
            var responses = new ArrayList<Http.Response>();
            for (var f : futures) {
                responses.add(f.get());
            }
            return responses;
        }
    }
}
