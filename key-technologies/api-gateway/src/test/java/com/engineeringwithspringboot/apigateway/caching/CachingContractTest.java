package com.engineeringwithspringboot.apigateway.caching;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apigateway.GatewayContractTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Episode 8: the gateway caches what is the same for everyone, and nothing else. The proof is how many
 * requests reached the catalog service, and whose cart each caller was shown.
 *
 * <p>Every test asks for its own URL ({@code &run=<uuid>}): the gateway's cache outlives a test, and a
 * leftover entry from an earlier test must not answer this one.
 */
public abstract class CachingContractTest extends GatewayContractTest {

    final String run = UUID.randomUUID().toString();

    String cart() {
        return "/cart?run=" + run;
    }

    @Test
    void theCatalogIsFetchedOnceForManyReaders() {
        for (int i = 0; i < 20; i++) {
            var response = gateway().get("/catalog/items/7?run=" + run);
            assertThat(response.status()).isEqualTo(200);
        }

        assertThat(backend("catalog").received()).as("requests that reached the catalog service").hasSize(1);
    }

    @Test
    void aCallerIsNeverShownSomeoneElsesCart() {
        gateway().post("/cart/items?run=" + run, "a book for alice", "X-Api-Key", "alice");
        var alices = gateway().get(cart(), "X-Api-Key", "alice");

        var bobs = gateway().get(cart(), "X-Api-Key", "bob");

        assertThat(alices.body()).contains("a book for alice");
        assertThat(bobs.body()).as("the cart bob was shown").doesNotContain("alice");
    }

    @Test
    void aCallerSeesTheirOwnChangeAtOnce() {
        gateway().get(cart(), "X-Api-Key", "carol");
        gateway().post("/cart/items?run=" + run, "a pen", "X-Api-Key", "carol");

        var after = gateway().get(cart(), "X-Api-Key", "carol");

        assertThat(after.body()).as("carol's cart right after she added a pen").contains("a pen");
    }
}
