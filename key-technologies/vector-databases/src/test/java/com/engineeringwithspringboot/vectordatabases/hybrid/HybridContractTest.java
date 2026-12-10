package com.engineeringwithspringboot.vectordatabases.hybrid;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.catalog.Catalog;
import com.engineeringwithspringboot.vectordatabases.catalog.Hit;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.search.CatalogSearch;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.DataClassRowMapper;

/**
 * Episode 6: one search box, two kinds of query. A shopper who types the model number from the box must get that item
 * in the top 5; a shopper who describes what they want must still get episode 1's relevance.
 */
@VectorIntegrationTest
public abstract class HybridContractTest {

    static final int K = 10;

    @Autowired Map<String, CatalogSearch> strategies;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void findsAnItemByItsModelNumber() {
        var misses = new TreeMap<String, String>();
        for (int kind = 0; kind < Catalog.KINDS.size(); kind++) {
            var item = Catalog.items().get(kind * Catalog.PER_KIND + 17);
            var top5 = explain.list(strategies.get(strategy()).search(item.code(), 5), new DataClassRowMapper<>(Hit.class));
            if (top5.stream().noneMatch(h -> h.id() == item.id())) misses.put(item.code(), item.name());
        }

        assertThat(misses).as("model numbers whose item was not in the top 5").isEmpty();
    }

    @Test
    void stillFindsWhatTheShopperMeans() {
        double sum = 0;
        for (var kind : Catalog.KINDS) {
            var hits = explain.list(strategies.get(strategy()).search(kind.query(), K), new DataClassRowMapper<>(Hit.class));
            sum += hits.stream().filter(h -> h.kind().equals(kind.name())).count() / (double) K;
        }

        assertThat(sum / Catalog.KINDS.size()).as("mean precision@%d", K).isGreaterThanOrEqualTo(0.8);
    }
}
