package com.engineeringwithspringboot.paymentsystem.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

/**
 * Episode 9: the shop learns that each payment succeeded, by a signed webhook, even though its endpoint was down
 * while the customers paid; and no payment failed because of it. {@code payments.notifications} on payment-service
 * and {@code webhooks.source} on webhook-service, set together: {@code in-request} ❌ | {@code stream}.
 */
abstract class NotificationContract extends SystemTest {

    protected abstract String option();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PAYMENTS, "payments.notifications", option()).set(Service.WEBHOOKS, "webhooks.source", option());
    }

    /**
     * Not the episode's lesson, so both options pass it: a shop that restarts registers its endpoint again, and gets
     * the same endpoint and secret back, not a second one (which would get every event twice, and whose secret the
     * restarted shop no longer has).
     */
    @Test
    void aRestartedShopKeepsOneEndpointAndItsSecret() {
        await().atMost(Duration.ofSeconds(20)).until(shop::webhooksRegistered);
        system.restart(Service.MERCHANT);
        await().atMost(Duration.ofSeconds(20)).until(shop::webhooksRegistered);

        assertThat(api.webhookEndpoints()).as("the shop's endpoints after a restart").hasSize(1);
        var id = newIntent(650);
        api.charge(id, Cards.APPROVED).ok();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(shop.webhooks())
                .filteredOn(w -> w.path("body").asString().contains(id))
                .as("webhooks about %s after the restart", id)
                .isNotEmpty()
                .allMatch(w -> w.path("verified").asBoolean()));
    }

    @Test
    void everyPaymentReachesTheShopOnceItsEndpointIsBack() {
        await().atMost(Duration.ofSeconds(20)).until(shop::webhooksRegistered);
        shop.webhooksDown(true);
        var paid = new ArrayList<String>();
        for (int i = 0; i < 5; i++) {
            var id = newIntent(700 + i);
            assertThat(api.charge(id, Cards.APPROVED).ok().path("status").asString())
                    .as("a payment while the shop's endpoint is down").isEqualTo("succeeded");
            paid.add(id);
        }
        shop.webhooksDown(false);

        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            var succeeded = shop.webhooks().stream()
                    .filter(w -> w.path("verified").asBoolean())
                    .filter(w -> "payment_intent.succeeded".equals(w.path("type").asString()))
                    .map(w -> w.path("body").asString())
                    .toList();
            for (var id : paid) {
                assertThat(succeeded).as("verified payment_intent.succeeded webhooks for %s", id)
                        .anyMatch(body -> body.contains(id));
            }
        });
    }
}
