package com.engineeringwithspringboot.apigateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import org.junit.jupiter.api.Test;

/**
 * Episode 1: the route table. Each request must reach the service its route names. The proof is which
 * backend received it, and the route id the gateway reports in {@code X-Gateway-Route}.
 */
public abstract class RoutingContractTest extends GatewayContractTest {

    @Test
    void anInvoiceGoesToBilling() {
        var response = gateway().get("/orders/42/invoice");

        assertThat(backend("billing").received())
                .as("billing received the invoice request (the gateway used route %s, orders got %s)",
                        response.header("X-Gateway-Route"), backend("orders").received())
                .hasSize(1);
        assertThat(backend("orders").received()).isEmpty();
        assertThat(response.header("X-Gateway-Route")).endsWith(".invoice");
    }

    @Test
    void versionTwoClientsGoToOrdersV2() {
        var response = gateway().get("/orders/42", "X-Api-Version", "2");

        assertThat(backend("orders-v2").received())
                .as("orders-v2 received the request (the gateway used route %s)", response.header("X-Gateway-Route"))
                .hasSize(1);
        assertThat(backend("orders").received()).isEmpty();
    }

    @Test
    void everythingElseUnderOrdersGoesToOrders() {
        var response = gateway().get("/orders/42");

        assertThat(response.status()).isEqualTo(200);
        assertThat(backend("orders").received()).singleElement()
                .satisfies(r -> assertThat(r.path()).isEqualTo("/orders/42"));
        assertThat(response.header("X-Gateway-Route")).endsWith(".orders");
    }

    @Test
    void aPathNoRouteMatchesIsA404FromTheGateway() {
        var response = gateway().get("/nothing-here");

        assertThat(response.status()).isEqualTo(404);
        assertThat(backends.all()).allSatisfy(b -> assertThat(b.received()).isEmpty());
    }
}
