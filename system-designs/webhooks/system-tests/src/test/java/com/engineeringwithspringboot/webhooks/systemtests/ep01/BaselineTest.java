package com.engineeringwithspringboot.webhooks.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.webhooks.systemtests.support.SystemTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Episode 1: the high-level design working end to end. A merchant registers an endpoint through the gateway
 * (subscription-service verifies it with a challenge), takes an order through its life (orders-service publishes
 * each change), and delivery-service signs and delivers every event to that endpoint, and to no other account's.
 */
class BaselineTest extends SystemTest {

    @Test
    void anOrdersEventsReachItsMerchantsEndpointSignedAndInFull() {
        var account = newAccount();
        var endpoint = activeEndpoint(account, "shop", CREATED, PAID, SHIPPED);

        var order = api.createOrder(account, 1250);
        api.pay(account, order);
        api.ship(account, order);

        await().atMost(Duration.ofSeconds(20)).until(() -> customer.applied("shop").size() == 3);
        assertThat(customer.events("shop", null)).as("every request verified and applied")
                .allSatisfy(r -> assertThat(r.get("verdict").asString()).isEqualTo("applied"))
                .extracting(r -> r.get("type").asString())
                .containsExactlyInAnyOrder(CREATED, PAID, SHIPPED);
        assertThat(customer.order(account, order).get("status").asString()).isEqualTo("SHIPPED");
        assertThat(customer.revenueCents(account)).isEqualTo(1250);

        // The merchant's delivery log, through the gateway: three deliveries, each delivered at the first attempt.
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(api.deliveries(account, endpoint.id()))
                .extracting(d -> d.get("status").asString()).containsExactly("DELIVERED", "DELIVERED", "DELIVERED"));
        assertThat(api.deliveries(account, endpoint.id())).allSatisfy(d -> {
            assertThat(d.get("attempts").asInt()).isEqualTo(1);
            assertThat(d.at("/log/0/statusCode").asInt()).isEqualTo(200);
        });
    }

    @Test
    void anOrderWithoutAnAmountIsRefused() {
        var account = newAccount();

        assertThat(api.createOrderResponse(account, java.util.Map.of()).status()).isEqualTo(400);
        assertThat(api.orders(account)).as("nothing created, so nothing published").isEmpty();
    }

    @Test
    void anotherAccountsEndpointReceivesNothing() {
        var merchantA = newAccount();
        var merchantB = newAccount();
        activeEndpoint(merchantA, "a", CREATED);
        activeEndpoint(merchantB, "b", CREATED);

        api.createOrder(merchantA, 100);
        api.createOrder(merchantA, 200);
        var bOrder = api.createOrder(merchantB, 300);

        await().atMost(Duration.ofSeconds(20)).until(() -> customer.applied("a").size() == 2
                && customer.applied("b").size() == 1);
        // b's one event is b's order; a's events were never sent to b, by any route.
        assertThat(customer.events("b", null)).singleElement()
                .satisfies(r -> assertThat(r.get("body").asString()).contains(bOrder.toString()));
        assertThat(orderIds(customer.events("a", null))).doesNotContain(bOrder.toString());
    }

    @Test
    void anEndpointThatDoesNotEchoTheChallengeStaysPendingAndGetsNothing() {
        var account = newAccount();
        customer.configure("stranger", List.of(), List.of(), true);
        var registration = api.register(account, customer.url("stranger"), CREATED).ok();
        assertThat(registration.at("/endpoint/status").asString()).isEqualTo("PENDING_VERIFICATION");
        var witness = activeEndpoint(account, "witness", CREATED);

        api.createOrder(account, 100);

        await().atMost(Duration.ofSeconds(20)).until(() -> customer.applied("witness").size() == 1);
        assertThat(customer.requests("stranger")).as("the challenge, and nothing after it").singleElement()
                .satisfies(r -> assertThat(r.get("type").asString()).isEqualTo("endpoint.verification"));
        assertThat(api.deliveries(account, witness.id())).hasSize(1);
    }

    private static List<String> orderIds(List<JsonNode> requests) {
        return requests.stream().map(r -> r.get("body").asString().replaceAll(".*\"orderId\":\"([^\"]+)\".*", "$1"))
                .toList();
    }
}
