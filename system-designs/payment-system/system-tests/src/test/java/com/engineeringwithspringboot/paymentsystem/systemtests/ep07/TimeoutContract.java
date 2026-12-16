package com.engineeringwithspringboot.paymentsystem.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.NetworkAdmin.Fault;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 7: the network doesn't answer in time. Either its answer was lost on the way back (it approved; the money
 * moved) or the request never reached it. The customer keeps trying to pay whenever the shop says the payment failed.
 * Whatever happened, the customer pays once, and our status ends up as the network's. {@code payments.on-timeout}:
 * {@code fail} ❌ | {@code inquire} | {@code reverse}.
 */
abstract class TimeoutContract extends SystemTest {

    protected abstract String option();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.PAYMENTS, "payments.on-timeout", option());
    }

    @Test
    void aLostResponseChargesTheCustomerOnce() {
        var id = newIntent(5000);
        network.fault(Fault.LOST_RESPONSE, 1);

        var attempts = payUntilPaid(id);

        assertThat(network.charged(id)).as("approvals not reversed for one purchase; our attempts: %s; the network's: %s",
                attempts, network.authorizations(id)).isEqualTo(1);
        assertThat(api.status(id)).isEqualTo("succeeded");
    }

    @Test
    void aLostRequestLetsTheCustomerPayAgain() {
        var id = newIntent(4200);
        network.fault(Fault.LOST_REQUEST, 1);

        var attempts = payUntilPaid(id);

        assertThat(network.charged(id)).as("our attempts: %s", attempts).isEqualTo(1);
        assertThat(api.status(id)).isEqualTo("succeeded");
    }

    /**
     * The customer at the checkout: pays, and pays again each time the intent is back to awaiting a card, until it
     * succeeded. While it is {@code processing} they wait. Returns each charge's transaction status.
     */
    private List<String> payUntilPaid(String id) {
        var attempts = new ArrayList<String>();
        attempts.add(api.charge(id, Cards.APPROVED).ok().path("status").asString());
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).until(() -> {
            var status = api.status(id);
            if ("requires_payment_method".equals(status)) {
                var retry = api.charge(id, Cards.APPROVED);
                attempts.add(retry.status() == 201 ? retry.json().path("status").asString() : "http " + retry.status());
            }
            return "succeeded".equals(api.status(id));
        });
        return attempts;
    }
}
