package com.engineeringwithspringboot.vectordatabases.models;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.catalog.Catalog;
import com.engineeringwithspringboot.vectordatabases.catalog.Hit;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.DataClassRowMapper;

/**
 * Episode 8: shoppers must not notice the migration. Episode 1's labelled queries keep a mean precision@10 of 0.8
 * halfway through the backfill, and after the cut-over.
 */
@VectorIntegrationTest
public abstract class ModelMigrationContractTest {

    static final int K = 10;
    static final double MIN_PRECISION = 0.8;

    @Autowired Map<String, ModelMigration> strategies;
    @Autowired Explain explain;

    protected abstract String strategy();

    ModelMigration migration() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void startFromTheOldModel() {
        migration().reset();
    }

    void assertShoppersStillFindThings() {
        var precision = new TreeMap<String, Double>();
        for (var kind : Catalog.KINDS) {
            var hits = explain.list(migration().search(kind.query(), K), new DataClassRowMapper<>(Hit.class));
            precision.put(kind.name(), hits.stream().filter(h -> h.kind().equals(kind.name())).count() / (double) K);
        }
        double mean = precision.values().stream().mapToDouble(d -> d).average().orElseThrow();

        assertThat(mean).as("precision@%d per kind: %s", K, precision).isGreaterThanOrEqualTo(MIN_PRECISION);
    }

    @Test
    void halfwayThroughTheBackfill() {
        migration().backfill(0.5);

        assertShoppersStillFindThings();
    }

    @Test
    void afterTheCutOver() {
        migration().backfill(1.0);
        migration().cutOver();

        assertShoppersStillFindThings();
    }
}
