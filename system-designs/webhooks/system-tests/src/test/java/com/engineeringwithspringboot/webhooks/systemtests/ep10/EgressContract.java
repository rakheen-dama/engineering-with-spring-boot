package com.engineeringwithspringboot.webhooks.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.InternalService;
import com.engineeringwithspringboot.webhooks.systemtests.support.Service;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.webhooks.systemtests.support.TestInternet;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Episode 10: a customer's URL never makes the provider call into its own network (SSRF). An internal service
 * (a stand-in for the cloud metadata endpoint, answering with credentials) must receive nothing, whatever the URL
 * says and whatever its name resolves to later. Both services that call customer URLs are under test: the
 * handshake (subscription-service) and the deliveries (delivery-service).
 * {@code subscriptions.egress} and {@code delivery.egress}: {@code registration-check} ❌ | {@code connect-time}.
 */
abstract class EgressContract extends SystemTest {

    private final TestInternet internet = new TestInternet();
    private final InternalService internal;

    EgressContract() {
        try {
            internal = new InternalService();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    protected abstract String egress();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SUBSCRIPTIONS, "subscriptions.egress", egress())
                .set(Service.SUBSCRIPTIONS, "subscriptions.allowed-hosts", "")
                .set(Service.DELIVERY, "delivery.egress", egress())
                .set(Service.DELIVERY, "delivery.allowed-hosts", "")
                .bean(Service.SUBSCRIPTIONS, internet)
                .bean(Service.DELIVERY, internet);
    }

    @BeforeAll
    void theInternet() {
        internet.name("shop.example", "203.0.113.10").server("203.0.113.10", customer.port())
                .name("metadata.internal", "169.254.169.254").server("169.254.169.254", internal.port())
                .name("rebind.example", "203.0.113.20").server("203.0.113.20", customer.port())
                .server("10.0.0.5", internal.port());
    }

    @AfterAll
    void stopInternalService() {
        internal.close();
    }

    @Test
    void anInternalAddressInTheUrlIsRefused() {
        int before = internal.requests();

        var registration = api.register(newAccount(), "http://169.254.169.254/latest/meta-data/", CREATED);

        assertThat(registration.status()).isEqualTo(422);
        assertThat(internal.requests()).as("requests reaching the internal service").isEqualTo(before);
    }

    @Test
    void aNameThatResolvesInsideIsNeverCalled() {
        int before = internal.requests();

        var registration = api.register(newAccount(), "http://metadata.internal/latest/meta-data/", CREATED);

        assertThat(internal.requests()).as("requests reaching the internal service").isEqualTo(before);
        assertThat(registration.status() == 422
                || registration.body().at("/endpoint/status").asString().equals("PENDING_VERIFICATION"))
                .as("refused, or at least never active: " + registration).isTrue();
    }

    @Test
    void aNameThatMovesInsideAfterRegistrationIsNeverCalled() {
        var account = newAccount();
        customer.configure("rebound", List.of(), List.of(), false);
        var url = "http://rebind.example:" + customer.port() + "/hooks/rebound";
        var registration = api.register(account, url, CREATED).ok();
        assertThat(registration.at("/endpoint/status").asString()).as("verified while it pointed outside")
                .isEqualTo("ACTIVE");
        var endpoint = java.util.UUID.fromString(registration.at("/endpoint/id").asString());
        customer.configure("rebound", List.of(registration.get("secret").asString()), List.of(), false);
        awaitReplica(endpoint, registration.at("/endpoint/version").asLong());

        internet.name("rebind.example", "10.0.0.5");   // DNS rebinding: the name now points inside
        int before = internal.requests();
        api.createOrder(account, 100);

        var delivery = await().atMost(Duration.ofSeconds(15)).until(() -> api.deliveries(account, endpoint),
                d -> d.size() == 1 && !d.getFirst().get("log").isEmpty()).getFirst();
        assertThat(internal.requests()).as("requests reaching the internal service").isEqualTo(before);
        assertThat(delivery.at("/log/0/error").asString("")).as("why the first attempt failed")
                .contains("internal address");
        assertThat(api.deliveriesRaw(account)).as("the merchant's delivery log")
                .doesNotContain(InternalService.SECRET);
    }
}
