package com.engineeringwithspringboot.apigateway.invalidation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.apigateway.GatewayClient;
import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Episode 9b: a price change lands while a read that already saw the old price is still on its way back
 * (the catalog holds its reply). The proof is the price the next reader is served, and {@code X-Cache}.
 * Every step waits on the one before it: no timing decides the order.
 */
public abstract class InvalidationRaceContractTest extends GatewayContractTest {

    final String item = "/catalog/items/" + UUID.randomUUID();

    @AfterEach
    void releaseCatalog() {
        backends.catalog().releaseReads();
    }

    @Test
    void aReadThatSawTheOldPriceDoesNotOutliveTheChange() throws Exception {
        var gateway = gateway();
        backends.catalog().holdReads();

        GatewayClient.Response slowRead;
        try (var reader = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = reader.submit(() -> gateway.get(item));   // reads 1999, its reply is held
            await().atMost(Duration.ofSeconds(1)).until(() -> backend("catalog").received().size() == 1);

            assertThat(gateway.put(item, "2499").status()).isEqualTo(204);   // the catalog changes; the gateway evicts
            backends.catalog().releaseReads();
            slowRead = pending.get();
        }

        var next = gateway.get(item);

        assertThat(slowRead.body()).contains("\"priceCents\":1999");   // it was right when it was read
        assertThat(next.body())
                .as("the price served after the change (the slow read's X-Cache: %s, this read's: %s)",
                        slowRead.header("X-Cache"), next.header("X-Cache"))
                .contains("\"priceCents\":2499");
    }

    @Test
    void withoutAWriteInBetweenTheFillIsStillCached() {
        var first = gateway().get(item);
        var second = gateway().get(item);

        assertThat(first.header("X-Cache")).isEqualTo("MISS");
        assertThat(second.header("X-Cache")).isEqualTo("HIT");
        assertThat(backend("catalog").received()).hasSize(1);
    }
}
