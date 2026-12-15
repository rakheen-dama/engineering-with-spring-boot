package com.engineeringwithspringboot.webhooks.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.CrashAfterCommit;
import com.engineeringwithspringboot.webhooks.systemtests.support.Service;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 2: an order that exists has its event delivered, even when orders-service dies right after committing
 * it. {@code orders.publish}: {@code dual-write} ❌ | {@code outbox}.
 */
abstract class PublishContract extends SystemTest {

    private final CrashAfterCommit crash = new CrashAfterCommit();

    protected abstract String publish();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.ORDERS, "orders.publish", publish()).bean(Service.ORDERS, crash);
    }

    @Test
    void everyCommittedOrderReachesItsSubscribers() {
        var account = newAccount();
        activeEndpoint(account, "books", CREATED);

        crash.next(3);
        for (int i = 0; i < 3; i++) {
            // The client sees an error: the process "died" before it could answer.
            assertThat(api.createOrderResponse(account, 100 + i).status()).isEqualTo(500);
        }
        system.restart(Service.ORDERS);

        var committed = api.orders(account);
        assertThat(committed).as("the orders were committed before the crash").hasSize(3);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(customer.applied("books"))
                .as("order.created delivered for every committed order")
                .extracting(r -> r.get("body").asString())
                .allSatisfy(body -> assertThat(committed.stream().anyMatch(id -> body.contains(id.toString()))).isTrue())
                .hasSize(3));
    }
}
