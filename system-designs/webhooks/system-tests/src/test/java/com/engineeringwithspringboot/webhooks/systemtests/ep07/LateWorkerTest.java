package com.engineeringwithspringboot.webhooks.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.Customer.Rule;
import com.engineeringwithspringboot.webhooks.systemtests.support.HoldStaleOutcome;
import com.engineeringwithspringboot.webhooks.systemtests.support.Service;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 7's other side: a worker whose lease ran out may still wake up and try to record what it saw. By then the
 * delivery belongs to another worker, so the late outcome changes nothing: here, a 410 seen before the endpoint
 * recovered must not cut the endpoint off after a newer attempt delivered the event.
 */
class LateWorkerTest extends SystemTest {

    private final HoldStaleOutcome stall = new HoldStaleOutcome();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.bean(Service.DELIVERY, stall).set(Service.DELIVERY, "delivery.lease", "3s");
    }

    @Test
    void aLateWorkersOutcomeChangesNothing() {
        var account = newAccount();
        var endpoint = activeEndpoint(account, "late", List.of(Rule.fail(410).times(1)), CREATED);
        try {
            api.createOrder(account, 100);
            await().atMost(Duration.ofSeconds(15)).until(stall::holding);
            // The lease runs out; another worker sends the delivery again, and the endpoint accepts it now.
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(api.deliveries(account, endpoint.id()))
                    .extracting(d -> d.get("status").asString()).containsExactly("DELIVERED"));
        } finally {
            stall.release();   // the first worker wakes up and records its 410
        }

        api.createOrder(account, 200);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(customer.applied("late"))
                .as("events delivered after the late 410 was recorded").hasSize(2));
        assertThat(api.deliveries(account, endpoint.id())).extracting(d -> d.get("status").asString())
                .containsOnly("DELIVERED");
    }
}
