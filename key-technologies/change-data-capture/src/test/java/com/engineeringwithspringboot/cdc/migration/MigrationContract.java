package com.engineeringwithspringboot.cdc.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.cdc.CdcIntegrationTest;
import com.engineeringwithspringboot.cdc.Faults;
import com.engineeringwithspringboot.cdc.Target;
import com.engineeringwithspringboot.cdc.search.Catalog;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 5. The application keeps writing during the migration, including while it starts (copy-then-stream:
 * between backfill and stream; stream-first: while Debezium creates the slot and snapshots the table).
 * Once it has caught up, shop_v2 holds exactly the rows the old database holds: none missing, none extra,
 * none stale.
 */
@CdcIntegrationTest
public abstract class MigrationContract {

    @Autowired Map<String, Migration> strategies;
    @Autowired Catalog catalog;
    @Autowired JdbcClient source;
    @Autowired Target target;
    @Autowired Faults faults;

    protected abstract String strategy();

    Migration migration() {
        return strategies.get(strategy());
    }

    @AfterEach
    void tearDown() {
        faults.reset();
        migration().reset();
    }

    @Test
    void nothingWrittenDuringTheMigrationIsLost() {
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 20; i++) ids.add(catalog.create("Book " + i, new BigDecimal("10.00")).id());

        // Writes that land while the migration is starting (each strategy's most exposed moment)...
        faults.runWhileStarting(() -> churn(ids.subList(0, 5), ids.get(19)));
        migration().start();
        // ...and writes after it has started.
        churn(ids.subList(5, 10), ids.get(18));

        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
            var old = RowHashes.of(source);
            var copy = RowHashes.of(target.shopV2());
            assertThat(RowHashes.differences(old, copy))
                    .as("products that differ between the old database (%d rows) and shop_v2 (%d rows)", old.size(), copy.size())
                    .isEmpty();
        });
    }

    private void churn(List<Long> reprice, long delete) {
        for (long id : reprice) catalog.reprice(id, new BigDecimal("99.00"));
        catalog.create("New arrival", new BigDecimal("15.00"));
        catalog.delete(delete);
    }
}
