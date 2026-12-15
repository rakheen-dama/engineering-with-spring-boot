package com.engineeringwithspringboot.webhooks.systemtests.ep04;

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
 * Episode 4: one slow endpoint doesn't hold back deliveries to the others, and ties up no more than its share
 * of the workers. {@code delivery.pipeline}: {@code inline} ❌ | {@code staged}.
 */
abstract class PipelineContract extends SystemTest {

    private static final int CAP = 4;

    protected abstract String pipeline();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.DELIVERY, "delivery.pipeline", pipeline())
                .set(Service.DELIVERY, "delivery.concurrency-per-endpoint", CAP)
                // Longer than this test waits: the slow endpoint's attempts are all still open when it checks.
                .set(Service.DELIVERY, "delivery.timeout", "15s")
                .set(Service.DELIVERY, "delivery.lease", "30s");
    }

    @Test
    void aSlowEndpointDoesNotHoldBackTheOthers() {
        var account = newAccount();
        activeEndpoint(account, "fast", CREATED);
        activeEndpoint(account, "slow", List.of(Rule.hold()), CREATED);
        try {
            for (int i = 0; i < 20; i++) {
                api.createOrder(account, 100 + i);
            }
            await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> assertThat(customer.applied("fast"))
                    .as("the fast endpoint's deliveries, while the slow one holds every request").hasSize(20));
            assertThat(customer.stats("slow").get("maxInFlight").asInt())
                    .as("requests held open at the slow endpoint at once").isLessThanOrEqualTo(CAP);
        } finally {
            customer.release("slow");
        }
    }
}
