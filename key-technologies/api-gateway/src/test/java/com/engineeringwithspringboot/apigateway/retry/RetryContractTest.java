package com.engineeringwithspringboot.apigateway.retry;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Episode 6: what the gateway does when a backend fails or is slow. It may retry a failed request, and it
 * gives up on a slow one after its read timeout ({@code spring.http.clients.read-timeout}). The proof is how
 * many requests the payments service received.
 */
public abstract class RetryContractTest extends GatewayContractTest {

    static final String CHARGE = "{\"card\":\"4242\",\"amountCents\":1999}";

    @AfterEach
    void releaseStalledCharge() {
        backends.payments().releaseStalled();
    }

    @Test
    void aReadSurvivesABriefOutage() {
        backends.payments().failNextReads(1);

        var response = gateway().get("/payments/7");

        assertThat(response.status()).isEqualTo(200);
        assertThat(backend("payments").received()).hasSize(2);
    }

    @Test
    void aChargeThatFailsAfterChargingIsMadeOnce() {
        backends.payments().failNextChargeAfterCharging();   // charged, then 503

        var response = gateway().post("/payments", CHARGE, "Content-Type", "application/json");

        assertThat(backend("payments").received())
                .as("charges the payments service received for one client request (the client got %d %s)",
                        response.status(), response.body())
                .filteredOn(r -> r.method().equals("POST"))
                .singleElement()
                .satisfies(charge -> assertThat(charge.body()).isEqualTo(CHARGE));
        assertThat(response.status()).isEqualTo(503);
    }

    @Test
    void aChargeWhoseReplyIsTooSlowIsAGatewayTimeout() {
        backends.payments().stallNextCharge();   // charged, but the reply outlasts the read timeout

        var response = gateway().post("/payments", CHARGE, "Content-Type", "application/json");

        assertThat(response.status()).as("what the client heard when payments was too slow").isEqualTo(504);
        assertThat(backend("payments").received()).filteredOn(r -> r.method().equals("POST")).hasSize(1);
    }
}
