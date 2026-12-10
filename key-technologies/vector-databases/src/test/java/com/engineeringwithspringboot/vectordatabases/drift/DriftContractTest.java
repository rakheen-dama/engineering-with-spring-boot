package com.engineeringwithspringboot.vectordatabases.drift;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import com.engineeringwithspringboot.vectordatabases.points.Recall;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 7: once the new arrivals are in, "more like this new item" must find 95% of the true 10 nearest, at once and
 * again after compaction, and searches for the old kinds must not suffer. The truth is the exact answer over all
 * 100,000 points ({@code points_flat}).
 */
@VectorIntegrationTest
public abstract class DriftContractTest {

    static final int K = 10;
    static final double MIN_RECALL = 0.95;

    @Autowired Map<String, Ingest> strategies;
    @Autowired Recall recall;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    Ingest ingest() {
        return strategies.get(strategy());
    }

    /** "More like this": 50 of the new items, and 50 of the old, used as queries. */
    List<Points.QueryPoint> items(String condition) {
        return jdbc.sql("""
                SELECT id::int AS qid, cluster, embedding::text AS vector FROM points
                WHERE %s AND id %% 7 = 0 ORDER BY id LIMIT 50""".formatted(condition))
                .query(Points.QueryPoint.class).list();
    }

    Recall.Result recallFor(List<Points.QueryPoint> queries) {
        return recall.of(queries, K, q -> ingest().nearest(q.vector(), K),
                q -> Query.of("SELECT id FROM points_flat ORDER BY embedding <=> ?::vector LIMIT ?", q.vector(), K));
    }

    @BeforeEach
    void growTheCatalogue() {
        ingest().reset();
        ingest().addNewArrivals();
    }

    @Test
    void findsNewArrivalsAsSoonAsTheyAreIn() {
        var result = recallFor(items("cluster >= " + Ingest.NEW_CLUSTERS_FROM));

        assertThat(result.mean()).as("recall@%d for new kinds: %s", K, result).isGreaterThanOrEqualTo(MIN_RECALL);
    }

    @Test
    void stillFindsTheOldKinds() {
        var result = recallFor(items("cluster < " + Ingest.NEW_CLUSTERS_FROM));

        assertThat(result.mean()).as("recall@%d for old kinds: %s", K, result).isGreaterThanOrEqualTo(MIN_RECALL);
    }

    @Test
    void findsEverythingAfterCompaction() {
        ingest().compact();

        var result = recallFor(items("cluster >= " + Ingest.NEW_CLUSTERS_FROM));

        assertThat(result.mean()).as("recall@%d for new kinds: %s", K, result).isGreaterThanOrEqualTo(MIN_RECALL);
    }
}
