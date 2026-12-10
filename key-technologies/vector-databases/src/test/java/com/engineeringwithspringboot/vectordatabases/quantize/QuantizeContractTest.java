package com.engineeringwithspringboot.vectordatabases.quantize;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import com.engineeringwithspringboot.vectordatabases.points.Recall;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 9: search through an index at most a quarter the size of episode 2's HNSW graph, and still find 95% of the
 * true 10 nearest by cosine distance.
 */
@VectorIntegrationTest
public abstract class QuantizeContractTest {

    static final int K = 10;

    @Autowired Map<String, CompactSearch> strategies;
    @Autowired Points points;
    @Autowired Recall recall;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void searchesThroughTheSmallIndex() {
        var plan = explain.plan(strategies.get(strategy()).nearest(points.query(1).vector(), K));

        assertThat(plan.indexes()).as("plan %s", plan).containsExactly("points_embedding_bq");
        assertThat(points.bytes("points_embedding_bq")).isLessThanOrEqualTo(points.bytes("points_embedding_hnsw") / 4);
    }

    @Test
    void findsTheTrueNearestNeighbours() {
        var result = recall.of(points.queries(), K, q -> strategies.get(strategy()).nearest(q.vector(), K),
                q -> Query.of("SELECT id FROM points_flat ORDER BY embedding <=> ?::vector LIMIT ?", q.vector(), K));

        assertThat(result.mean()).as("recall@%d: %s", K, result).isGreaterThanOrEqualTo(0.95);
    }
}
