package com.engineeringwithspringboot.webhooks.systemtests.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One system per test class: {@link #configure} chooses the options, the tests act as merchants (through the
 * gateway) and customers (on the receiver), and assert on what each service reports.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    public static final String CREATED = "order.created";
    public static final String PAID = "order.paid";
    public static final String SHIPPED = "order.shipped";

    /** An active endpoint: its id, the secret it signs with, its version. */
    public record Endpoint(UUID id, String secret, long version) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    protected SystemUnderTest system;
    protected Api api;
    protected Customer customer;

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    @BeforeAll
    void startSystem() {
        var builder = SystemUnderTest.builder();
        configure(builder);
        system = builder.start();
        api = new Api(system.uri(Service.GATEWAY));
        customer = new Customer(system.uri(Service.RECEIVER));
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }

    protected static String newAccount() {
        return "acct_" + UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * Sets up a customer hook, registers it as an endpoint (the handshake makes it active), gives the hook the
     * secret, and waits until delivery-service's copy has it: a webhook for an event produced before that may
     * be missed, which is the replica's stated staleness, not what these tests are about.
     */
    protected Endpoint activeEndpoint(String account, String hook, List<Customer.Rule> rules, String... types) {
        customer.configure(hook, List.of(), List.of(), false);
        var registration = api.register(account, customer.url(hook), types).ok();
        assertThat(registration.at("/endpoint/status").asString()).as(registration.toString()).isEqualTo("ACTIVE");
        var endpoint = new Endpoint(UUID.fromString(registration.at("/endpoint/id").asString()),
                registration.get("secret").asString(), registration.at("/endpoint/version").asLong());
        customer.configure(hook, List.of(endpoint.secret()), rules, false);
        awaitReplica(endpoint.id(), endpoint.version());
        return endpoint;
    }

    protected Endpoint activeEndpoint(String account, String hook, String... types) {
        return activeEndpoint(account, hook, List.of(), types);
    }

    /** Waits until delivery-service's copy of the endpoint is at least at {@code version}. */
    protected JsonNode awaitReplica(UUID endpoint, long version) {
        var delivery = RestClient.create(system.uri(Service.DELIVERY).toString());
        return await().atMost(Duration.ofSeconds(15)).until(
                () -> delivery.get().uri("/internal/replica/{id}", endpoint)
                        .exchange((req, res) -> res.getStatusCode().value() == 200
                                ? JSON.readTree(new String(res.getBody().readAllBytes())) : null),
                replica -> replica != null && replica.get("version").asLong() >= version);
    }
}
