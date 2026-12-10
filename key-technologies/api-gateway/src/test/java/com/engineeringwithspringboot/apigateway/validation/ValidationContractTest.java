package com.engineeringwithspringboot.apigateway.validation;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import org.junit.jupiter.api.Test;

/**
 * Episode 2: a request that was never going to succeed must stop at the gateway. The proof is that the
 * orders service received nothing; the status code says why.
 */
public abstract class ValidationContractTest extends GatewayContractTest {

    static final String KEY = "demo-key-1";
    static final String ORDER = "{\"sku\":\"BOOK-42\",\"quantity\":2}";

    @Test
    void aValidOrderReachesTheOrdersServiceUnchanged() {
        var response = gateway().post("/orders", ORDER, "X-Api-Key", KEY, "Content-Type", "application/json");

        assertThat(response.status()).isEqualTo(201);
        assertThat(backend("orders").received()).singleElement()
                .satisfies(r -> assertThat(r.body()).isEqualTo(ORDER));
    }

    @Test
    void noApiKeyStopsAtTheGateway() {
        var response = gateway().post("/orders", ORDER, "Content-Type", "application/json");

        assertThat(backend("orders").received()).as("requests the orders service received").isEmpty();
        assertThat(response.status()).isEqualTo(401);
    }

    @Test
    void brokenJsonStopsAtTheGateway() {
        var response = gateway().post("/orders", "{\"sku\":\"BOOK-42\",\"quan", "X-Api-Key", KEY);

        assertThat(backend("orders").received()).as("requests the orders service received").isEmpty();
        assertThat(response.status()).isEqualTo(400);
    }

    @Test
    void anOrderOfTheWrongShapeStopsAtTheGateway() {
        var response = gateway().post("/orders", "{\"quantity\":-3}", "X-Api-Key", KEY);

        assertThat(backend("orders").received()).as("requests the orders service received").isEmpty();
        assertThat(response.status()).isEqualTo(400);
    }

    @Test
    void anOversizedBodyStopsAtTheGateway() {
        var padding = "x".repeat(4_000);
        var huge = "{\"sku\":\"BOOK-42\",\"quantity\":2,\"note\":\"" + padding + "\"}";

        var response = gateway().post("/orders", huge, "X-Api-Key", KEY);

        assertThat(backend("orders").received()).as("requests the orders service received").isEmpty();
        assertThat(response.status()).isEqualTo(413);
    }

    @Test
    void anOversizedChunkedBodyStopsAtTheGateway() {
        var huge = "{\"sku\":\"BOOK-42\",\"quantity\":2,\"note\":\"" + "x".repeat(4_000) + "\"}";

        var response = gateway().postChunked("/orders", huge, "X-Api-Key", KEY);

        assertThat(backend("orders").received())
                .as("requests the orders service received (a chunked body declares no Content-Length)").isEmpty();
        assertThat(response.status()).isEqualTo(413);
    }
}
