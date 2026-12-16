package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import tools.jackson.databind.JsonNode;

/**
 * One system per test class: {@link #configure} chooses the options. The tests act as the merchant's server (the API,
 * signed), as the customer's browser (the shop, the card iframe), and as the outside world (the network's faults),
 * and assert on what each part reports. Each test uses its own PaymentIntents, so tests in one class don't interfere.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    protected SystemUnderTest system;
    protected Api api;
    protected NetworkAdmin network;
    protected Shop shop;
    protected Browser browser;

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    /** How the test's merchant server authenticates: as the gateway expects, signed unless an episode says. */
    protected Api.Auth auth() {
        return Api.Auth.SIGNED;
    }

    @BeforeAll
    void startSystem() {
        var builder = SystemUnderTest.builder();
        configure(builder);
        system = builder.start();
        api = new Api(system.uri(Service.GATEWAY), system.merchant(), auth());
        network = new NetworkAdmin(system.uri(Service.NETWORK));
        shop = new Shop(system.uri(Service.MERCHANT));
        browser = new Browser(system.uri(Service.GATEWAY));
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }

    /** A second merchant, onboarded now (payment-service's internal API), calling with its own keys. */
    protected Api otherMerchant() {
        var created = Http.post(system.uri(Service.PAYMENTS).resolve("/internal/merchants"), java.util.Map.of("name", "Other")).ok();
        return new Api(system.uri(Service.GATEWAY), new MerchantKeys(created.path("id").asString(),
                created.path("publishableKey").asString(), created.path("secretKey").asString()), auth());
    }

    /** A new PaymentIntent of the demo merchant. */
    protected String newIntent(long amount) {
        return api.createIntent(amount).path("id").asString();
    }

    /** Waits until the intent satisfies {@code condition}; returns it. */
    protected JsonNode awaitIntent(String intentId, Duration within, Predicate<JsonNode> condition) {
        return await().atMost(within).pollInterval(Duration.ofMillis(100)).until(() -> api.intent(intentId), condition);
    }

    protected JsonNode awaitStatus(String intentId, String status, Duration within) {
        return awaitIntent(intentId, within, i -> status.equals(i.path("status").asString()));
    }
}
