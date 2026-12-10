package com.engineeringwithspringboot.cdc.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.cdc.CdcIntegrationTest;
import com.engineeringwithspringboot.cdc.Faults;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episodes 1-3. Whatever happens to a product in Postgres, the strategy's Elasticsearch index ends up saying
 * the same thing: same name, price and row version, and no document for a deleted row. "Ends up" means within
 * 20 seconds; the copy is allowed to lag, not to be wrong.
 */
@CdcIntegrationTest
public abstract class IndexSyncContract {

    @Autowired Map<String, IndexSync> strategies;
    @Autowired SearchIndex indices;
    @Autowired JdbcClient jdbc;
    @Autowired Faults faults;

    protected abstract String strategy();

    IndexSync sync() {
        return strategies.get(strategy());
    }

    @AfterEach
    void disarm() {
        faults.reset();
    }

    @Test
    void everyChangeReachesTheSearchCopy() {
        long dune = sync().create("Dune", new BigDecimal("9.99"));
        long emma = sync().create("Emma", new BigDecimal("7.50"));
        sync().reprice(dune, new BigDecimal("11.00"));
        sync().reprice(dune, new BigDecimal("12.00"));

        assertSearchCopyMatchesPostgres(dune, emma);
    }

    @Test
    void aDeletedProductLeavesTheSearchCopy() {
        long dune = sync().create("Dune", new BigDecimal("9.99"));
        assertSearchCopyMatchesPostgres(dune);

        sync().delete(dune);

        assertSearchCopyMatchesPostgres(dune);
    }

    @Test
    void aCrashBetweenPostgresAndElasticsearchIsRepaired() {
        long dune = sync().create("Dune", new BigDecimal("9.99"));
        assertSearchCopyMatchesPostgres(dune);

        faults.crashBeforeIndexing(sync().index(), dune, 2);
        try {
            sync().reprice(dune, new BigDecimal("12.00"));   // Postgres commits v2, then the process dies
        } catch (Faults.SimulatedCrash expected) {
            // the app restarts; whatever it does in the background now has to repair the copy
        }

        assertSearchCopyMatchesPostgres(dune);
    }

    @Test
    void aTransactionThatCommitsLateIsNotSkipped() throws Exception {
        long dune = sync().create("Dune", new BigDecimal("9.99"));
        long emma = sync().create("Emma", new BigDecimal("7.50"));
        assertSearchCopyMatchesPostgres(dune, emma);

        var slow = faults.holdCommit(dune);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> sync().reprice(dune, new BigDecimal("20.00")));  // stamps updated_at, stays open
            slow.awaitReached();

            sync().reprice(emma, new BigDecimal("30.00"));    // starts later, commits first
            assertSearchCopyMatchesPostgres(emma);             // the copy has caught up with emma

            slow.release();                                    // dune's change commits now
            first.get();
        }

        assertSearchCopyMatchesPostgres(dune, emma);
    }

    record Row(String name, BigDecimal price, long version) {
    }

    void assertSearchCopyMatchesPostgres(long... ids) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(250)).untilAsserted(() -> {
            try {
                sync().sync();
            } catch (Faults.SimulatedCrash restartAndCarryOn) {
                // the poller died mid-round; the next round runs after the restart
            }
            indices.refresh(sync().index());
            for (long id : ids) {
                var row = jdbc.sql("SELECT name, price, version FROM products WHERE id = :id")
                        .param("id", id).query(Row.class).optional();
                var hit = indices.get(sync().index(), id);
                if (row.isEmpty()) {
                    assertThat(hit).as("product %d was deleted from Postgres, but %s still finds it", id, sync().index()).isEmpty();
                    continue;
                }
                assertThat(hit).as("product %d is in %s", id, sync().index()).isPresent();
                var doc = hit.get().doc();
                assertThat(doc.version()).as("version of product %d (Postgres says v%d, price %s; %s says price %s)",
                        id, row.get().version(), row.get().price(), sync().index(), doc.price()).isEqualTo(row.get().version());
                assertThat(doc.price()).as("price of product %d", id).isEqualByComparingTo(row.get().price());
                assertThat(doc.name()).isEqualTo(row.get().name());
            }
        });
    }
}
