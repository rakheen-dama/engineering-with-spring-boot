package com.engineeringwithspringboot.vectordatabases.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.catalog.Catalog;
import com.engineeringwithspringboot.vectordatabases.catalog.Hit;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.DataClassRowMapper;

/**
 * Episode 1: a shopper describes what they want in their own words. Each kind of product has one labelled query that
 * shares no word with the catalogue ("somewhere cozy for my kitten to nap" for cat beds). Of the top 10 results, how
 * many are that kind of product? Averaged over all 24 kinds, at least 8.
 */
@VectorIntegrationTest
public abstract class SearchContractTest {

    static final int K = 10;
    static final double MIN_PRECISION = 0.8;

    @Autowired Map<String, CatalogSearch> strategies;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void findsWhatTheShopperMeansNotWhatTheyTyped() {
        var precision = new TreeMap<String, Double>();
        for (var kind : Catalog.KINDS) {
            var hits = explain.list(strategies.get(strategy()).search(kind.query(), K), new DataClassRowMapper<>(Hit.class));
            precision.put(kind.name(), hits.stream().filter(h -> h.kind().equals(kind.name())).count() / (double) K);
        }
        double mean = precision.values().stream().mapToDouble(d -> d).average().orElseThrow();

        assertThat(mean).as("precision@%d per kind: %s", K, precision).isGreaterThanOrEqualTo(MIN_PRECISION);
    }
}
