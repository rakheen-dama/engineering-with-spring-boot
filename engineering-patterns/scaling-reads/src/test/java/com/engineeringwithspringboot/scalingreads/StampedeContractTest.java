package com.engineeringwithspringboot.scalingreads;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.scalingreads.stampede.HeldMissGate;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * A stampede: many readers find the cache empty at the same moment, before any of them has filled it. Left to the
 * scheduler that moment happens only sometimes (with one CPU, the first reader can miss, load and fill before the
 * others even look), so the readers are held at {@link HeldMissGate} until all of them have missed, then released
 * together.
 */
public abstract class StampedeContractTest extends FreshnessContractTest {

    protected static final int CONCURRENCY = 20;

    @Autowired
    protected ReadMetrics readMetrics;

    @Autowired
    protected StringRedisTemplate redis;

    @Autowired
    protected HeldMissGate gate;

    protected abstract int maxDbReadsOnStampede();

    @AfterEach
    void disarmGate() {
        gate.disarm();
    }

    /** Waits up to 30 s for background readers to finish, ignoring how they ended; the test asserts on that itself. */
    protected static void awaitQuietly(CompletableFuture<?> work) {
        try {
            work.get(30, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // the caller is already failing, or reads the outcome itself
        }
    }

    @Test
    void concurrentColdCacheReads_dbHitCount() throws Exception {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        readMetrics.reset();

        var held = gate.hold(CONCURRENCY);
        var race = CompletableFuture.supplyAsync(() -> {
            try {
                return Race.run(CONCURRENCY, _ -> strategy(strategy()).getProduct(productId));
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        });
        try {
            held.awaitArrivals();   // every reader has found the cache empty
        } finally {
            held.open();
            awaitQuietly(race);     // no reader outlives the test, even if the arrivals never came
        }
        List<Race.Outcome<ProductView>> outcomes = race.get(30, TimeUnit.SECONDS);

        var views = Race.values(outcomes);
        assertThat(views).hasSize(CONCURRENCY);
        assertThat(views).allSatisfy(v -> assertThat(v.id()).isEqualTo(productId));

        assertThat(readMetrics.dbReadCount())
                .as("DB reads when all %d readers missed the cold cache before any of them filled it", CONCURRENCY)
                .isLessThanOrEqualTo(maxDbReadsOnStampede());
    }
}
