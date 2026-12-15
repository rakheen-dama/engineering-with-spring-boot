package com.engineeringwithspringboot.webhooks.systemtests.ep08;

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
 * Episode 8: once a delivery can be retried, events arrive out of order (Stripe: "doesn't guarantee the delivery
 * of events in the order that they're generated"), however carefully the queue keeps them in order. The customer's
 * copy must still end at the latest state. {@code receiver.apply}: {@code arrival-order} ❌ | {@code version-check}.
 */
abstract class OrderingContract extends SystemTest {

    protected abstract String apply();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.RECEIVER, "receiver.apply", apply())
                // The held retry below must still be open when the test releases it.
                .set(Service.DELIVERY, "delivery.timeout", "15s")
                .set(Service.DELIVERY, "delivery.lease", "30s");
    }

    @Test
    void aLatePaymentDoesNotUndoTheShipment() {
        var account = newAccount();
        // order.paid fails once, and its retry is held until the test lets it through.
        activeEndpoint(account, "mirror",
                List.of(Rule.fail(503).forType(PAID).times(1), Rule.hold().forType(PAID)), CREATED, PAID, SHIPPED);
        var order = api.createOrder(account, 900);
        await().atMost(Duration.ofSeconds(15)).until(() -> customer.order(account, order) != null);

        api.pay(account, order);
        await().atMost(Duration.ofSeconds(15)).until(() -> customer.events("mirror", PAID).size() == 1);
        api.ship(account, order);
        await().atMost(Duration.ofSeconds(15)).until(
                () -> customer.order(account, order).get("status").asString().equals("SHIPPED"));
        await().atMost(Duration.ofSeconds(15)).until(() -> customer.stats("mirror").get("inFlight").asInt() == 1);

        customer.release("mirror");   // the retried order.paid arrives, after order.shipped
        await().atMost(Duration.ofSeconds(15)).until(() -> customer.events("mirror", PAID).stream()
                .anyMatch(p -> p.get("status").asInt() == 200));

        var mirrored = customer.order(account, order);
        assertThat(mirrored.get("status").asString()).as("the customer's copy of the order").isEqualTo("SHIPPED");
        assertThat(mirrored.get("version").asInt()).isEqualTo(3);
    }
}
