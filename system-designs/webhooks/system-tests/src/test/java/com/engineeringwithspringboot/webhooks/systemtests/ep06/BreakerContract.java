package com.engineeringwithspringboot.webhooks.systemtests.ep06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.Customer.Rule;
import com.engineeringwithspringboot.webhooks.systemtests.support.Service;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 6: an endpoint that is down gets a few probes, not every pending delivery's retries, and nothing is
 * lost once it is back. {@code delivery.breaker}: {@code none} ❌ | {@code per-endpoint}.
 */
abstract class BreakerContract extends SystemTest {

    private static final int THRESHOLD = 5;
    private static final int CAP = 4;
    private static final Duration COOLDOWN = Duration.ofSeconds(1);

    protected abstract String breaker();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.DELIVERY, "delivery.breaker", breaker())
                .set(Service.DELIVERY, "delivery.breaker-threshold", THRESHOLD)
                .set(Service.DELIVERY, "delivery.breaker-cooldown", "1s")
                .set(Service.DELIVERY, "delivery.concurrency-per-endpoint", CAP)
                .set(Service.DELIVERY, "delivery.retry-base", "200ms")
                .set(Service.DELIVERY, "delivery.retry-cap", "1s")
                // Plenty: here no delivery should die, with or without the breaker.
                .set(Service.DELIVERY, "delivery.max-attempts", 1000);
    }

    @Test
    void aDownEndpointIsProbedNotHammeredAndLosesNothing() throws InterruptedException {
        var account = newAccount();
        var endpoint = activeEndpoint(account, "down", List.of(Rule.fail(503)), CREATED);

        long start = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            api.createOrder(account, 100 + i);
        }
        Thread.sleep(3000);   // the outage goes on
        int duringOutage = customer.events("down", null).size();
        double seconds = (System.nanoTime() - start) / 1e9;
        customer.configure("down", List.of(endpoint.secret()), List.of(), false);

        // Up to THRESHOLD failures (plus those already in flight) open it; then one probe per cooldown.
        int bound = THRESHOLD + CAP + (int) Math.ceil(seconds / COOLDOWN.toSeconds()) + 2;
        assertThat(duringOutage).as("requests to the endpoint in a %.1f s outage", seconds).isLessThanOrEqualTo(bound);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(customer.applied("down"))
                .as("every event delivered once the endpoint is back").hasSize(100));
    }
}
