package com.engineeringwithspringboot.scalingreads.stampede;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.scalingreads.ProductView;
import com.engineeringwithspringboot.scalingreads.StampedeContractTest;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CoalescedCacheStrategyTest extends StampedeContractTest {

    @Override
    protected String strategy() {
        return "coalesced";
    }

    @Override
    protected int maxDbReadsOnStampede() {
        return 1;
    }

    @BeforeEach
    void flushCache() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    }

    /**
     * The late reader: it misses the cache, and before it reaches the in-flight map another reader has missed, loaded,
     * filled the cache and left. Finding no load in flight, it must not go to the database again.
     */
    @Test
    void aReaderThatMissedJustBeforeTheFillDoesNotLoadAgain() throws Exception {
        readMetrics.reset();
        var held = gate.hold(1);
        var late = CompletableFuture.supplyAsync(() -> strategy(strategy()).getProduct(productId));
        ProductView first;
        try {
            held.awaitArrivals();   // the late reader has missed and is held
            first = strategy(strategy()).getProduct(productId);   // misses, loads, fills, leaves
        } finally {
            held.open();
            awaitQuietly(late);     // the late reader never outlives the test
        }

        assertThat(late.get(10, TimeUnit.SECONDS)).isEqualTo(first);
        assertThat(readMetrics.dbReadCount())
                .as("DB reads for two readers that both missed, the second one arriving after the first had filled the cache")
                .isEqualTo(1);
    }
}
