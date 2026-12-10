package com.engineeringwithspringboot.vectordatabases.shape;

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
 * Episode 3: an HNSW index only helps the queries it can answer. EXPLAIN must show an index scan on
 * {@code points_embedding_hnsw}, and the rows must still be the cosine nearest neighbours.
 */
@VectorIntegrationTest
public abstract class ShapeContractTest {

    static final int K = 10;
    static final String INDEX = "points_embedding_hnsw";

    @Autowired Map<String, QueryShape> strategies;
    @Autowired Points points;
    @Autowired Recall recall;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void usesTheVectorIndex() {
        var plan = explain.plan(strategies.get(strategy()).nearest(points.query(7).vector(), K));

        assertThat(plan.indexes()).as("plan %s", plan).contains(INDEX);
        assertThat(plan.seqScans("points")).as("plan %s", plan).isFalse();
    }

    @Test
    void returnsTheCosineNearestNeighbours() {
        var result = recall.of(points.queries(), K, q -> strategies.get(strategy()).nearest(q.vector(), K),
                q -> Query.of("SELECT id FROM points ORDER BY embedding <=> ?::vector LIMIT ?", q.vector(), K));

        assertThat(result.mean()).as("recall@%d: %s", K, result).isGreaterThanOrEqualTo(0.95);
    }
}
