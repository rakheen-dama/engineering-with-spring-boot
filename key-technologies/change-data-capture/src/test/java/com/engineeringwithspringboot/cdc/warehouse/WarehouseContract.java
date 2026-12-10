package com.engineeringwithspringboot.cdc.warehouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.cdc.CdcIntegrationTest;
import com.engineeringwithspringboot.cdc.SourceReads;
import com.engineeringwithspringboot.cdc.Target;
import com.engineeringwithspringboot.cdc.search.Catalog;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4. The warehouse holds every version of every product that was ever committed, and a tombstone for
 * each delete; and loading it does not cost the production database a read of rows that did not change.
 */
@CdcIntegrationTest
public abstract class WarehouseContract {

    @Autowired Map<String, WarehouseLoad> strategies;
    @Autowired Catalog catalog;
    @Autowired Target target;
    @Autowired DataSource dataSource;

    protected abstract String strategy();

    WarehouseLoad loader() {
        return strategies.get(strategy());
    }

    @Test
    void everyCommittedVersionReachesTheWarehouse() {
        long dune = catalog.create("Dune", new BigDecimal("9.99")).id();
        loader().load();                                      // tonight's run
        catalog.reprice(dune, new BigDecimal("10.99"));       // during the day: three price changes
        catalog.reprice(dune, new BigDecimal("12.99"));
        catalog.reprice(dune, new BigDecimal("11.49"));
        loader().load();                                      // tomorrow night's run
        catalog.delete(dune);
        loader().load();

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(history(dune)).as("versions of product %d in the warehouse", dune)
                        .containsExactly("v1", "v2", "v3", "v4", "v4 deleted"));
    }

    @Test
    void aLoadReadsOnlyTheRowsThatChanged() throws Exception {
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 200; i++) ids.add(catalog.create("Book " + i, new BigDecimal("5.00")).id());
        long last = ids.getLast();
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            loader().load();
            assertThat(history(last)).contains("v1");
        });

        catalog.reprice(last, new BigDecimal("6.00"));        // one row changes
        long before = SourceReads.of(dataSource, "products");
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            loader().load();
            assertThat(history(last)).contains("v2");
        });
        long read = SourceReads.of(dataSource, "products") - before;

        assertThat(read).as("rows Postgres read from products to load 1 changed row (pg_stat_user_tables)")
                .isLessThanOrEqualTo(1);
    }

    private List<String> history(long productId) {
        return target.warehouse().sql("""
                        SELECT 'v' || version || CASE WHEN deleted THEN ' deleted' ELSE '' END FROM product_history
                        WHERE loaded_by = :by AND product_id = :id ORDER BY version, deleted
                        """)
                .param("by", loader().name()).param("id", productId).query(String.class).list();
    }
}
