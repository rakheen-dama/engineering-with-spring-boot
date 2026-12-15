package com.engineeringwithspringboot.webhooks.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.CrashAfterResponse;
import com.engineeringwithspringboot.webhooks.systemtests.support.Service;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 7: at-least-once delivery means a webhook can arrive twice; the customer's effect must happen once.
 * The provider can't prevent the duplicate (its worker died after the 2xx and before recording it), but it sends
 * the same {@code webhook-id} both times. {@code receiver.dedupe}: {@code none} ❌ | {@code webhook-id}.
 */
abstract class DuplicateContract extends SystemTest {

    private final CrashAfterResponse crash = new CrashAfterResponse();

    protected abstract String dedupe();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.RECEIVER, "receiver.dedupe", dedupe())
                .bean(Service.DELIVERY, crash)
                .set(Service.DELIVERY, "delivery.lease", "3s");
    }

    @Test
    void aPaymentDeliveredTwiceIsBookedOnce() {
        var account = newAccount();
        var endpoint = activeEndpoint(account, "books", CREATED, PAID);
        var order = api.createOrder(account, 4200);
        await().atMost(Duration.ofSeconds(15)).until(() -> customer.applied("books").size() == 1);

        crash.arm();
        api.pay(account, order);

        var payments = await().atMost(Duration.ofSeconds(20))
                .until(() -> customer.events("books", PAID), p -> p.size() == 2);
        assertThat(payments).as("one event, sent twice with the same webhook-id")
                .extracting(p -> p.at("/headers/webhook-id").asString()).containsOnly(payments.getFirst()
                        .at("/headers/webhook-id").asString());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(api.deliveries(account, endpoint.id()))
                .extracting(d -> d.get("status").asString()).containsOnly("DELIVERED"));
        assertThat(customer.revenueCents(account)).as("revenue booked for one payment of 4200").isEqualTo(4200);
    }
}
