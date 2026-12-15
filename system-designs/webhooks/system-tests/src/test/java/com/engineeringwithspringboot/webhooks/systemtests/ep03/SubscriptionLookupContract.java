package com.engineeringwithspringboot.webhooks.systemtests.ep03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.Service;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Episode 3: deliveries don't depend on the control plane being up, and a change to an endpoint still reaches
 * them. {@code delivery.subscriptions}: {@code sync-lookup} ❌ | {@code replica}.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
abstract class SubscriptionLookupContract extends SystemTest {

    protected abstract String lookup();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.DELIVERY, "delivery.subscriptions", lookup());
    }

    @Test
    @Order(1)
    void aDisabledEndpointStopsReceiving() {
        var account = newAccount();
        var leaving = activeEndpoint(account, "leaving", CREATED);
        activeEndpoint(account, "staying", CREATED);

        var disabled = api.disable(account, leaving.id());
        awaitReplica(leaving.id(), disabled.get("version").asLong());
        api.createOrder(account, 100);

        await().atMost(Duration.ofSeconds(15)).until(() -> customer.applied("staying").size() == 1);
        assertThat(customer.events("leaving", null)).isEmpty();
    }

    @Test
    @Order(2)
    void deliveriesGoOnWhileSubscriptionServiceIsDown() {
        var account = newAccount();
        activeEndpoint(account, "steady", CREATED);

        system.stop(Service.SUBSCRIPTIONS);
        try {
            for (int i = 0; i < 20; i++) {
                api.createOrder(account, 100 + i);
            }
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(customer.applied("steady"))
                    .as("events delivered while subscription-service is down").hasSize(20));
        } finally {
            system.start(Service.SUBSCRIPTIONS);
        }
    }
}
