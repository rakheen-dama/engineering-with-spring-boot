package com.engineeringwithspringboot.apigateway.stampede;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.apigateway.GatewayClient;
import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Episode 10: a burst of readers on an item nobody has read yet, while the catalog service is slow (its
 * reads are held until the test releases them). The proof is how many reads reached the catalog service,
 * and how many responses the gateway marked {@code X-Cache: MISS}.
 */
public abstract class StampedeContractTest extends GatewayContractTest {

    static final int READERS = 50;

    @AfterEach
    void releaseCatalog() {
        backends.catalog().releaseReads();
    }

    @Test
    void aColdItemIsFetchedOnceUnderABurst() throws Exception {
        var item = "/catalog/items/" + UUID.randomUUID();
        var gateway = gateway();
        backends.catalog().holdReads();

        var start = new CountDownLatch(1);
        var responses = new ArrayList<Future<GatewayClient.Response>>();
        try (var readers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < READERS; i++) {
                responses.add(readers.submit(() -> {
                    start.await();
                    return gateway.get(item);
                }));
            }
            start.countDown();
            // Give the burst time to reach the catalog: all of it if nothing stops it. Not reaching 50 is
            // not a failure in itself; the assertions below say what happened. Shorter than the gateway's
            // read timeout (2 s), or the held fetch itself would time out.
            try {
                await().atMost(Duration.ofSeconds(1)).until(() -> backend("catalog").received().size() >= READERS);
            } catch (ConditionTimeoutException heldBackByTheGateway) {
                // expected when the gateway coalesces
            }
            backends.catalog().releaseReads();
        }

        var cacheResults = new ArrayList<String>();
        for (var response : responses) {
            assertThat(response.get().status()).isEqualTo(200);
            assertThat(response.get().body()).contains(item.substring(item.lastIndexOf('/') + 1));
            cacheResults.add(response.get().header("X-Cache"));
        }
        assertThat(backend("catalog").received())
                .as("reads that reached the catalog service for %d readers of one cold item", READERS)
                .hasSize(1);
        assertThat(cacheResults).as("X-Cache of each response").filteredOn("MISS"::equals).hasSize(1);
    }
}
