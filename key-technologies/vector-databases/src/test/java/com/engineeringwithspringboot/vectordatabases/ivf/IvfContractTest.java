package com.engineeringwithspringboot.vectordatabases.ivf;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import com.engineeringwithspringboot.vectordatabases.points.Recall;
import com.engineeringwithspringboot.vectordatabases.points.Tables;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4: IVF trades recall for a cheaper index. It must still find 95% of the true 10 nearest with the default
 * probes, through the index, and take less space than episode 2's HNSW graph.
 */
@VectorIntegrationTest
public abstract class IvfContractTest {

    static final int K = 10;

    @Autowired Map<String, IvfBuild> strategies;
    @Autowired Points points;
    @Autowired Recall recall;
    @Autowired Explain explain;
    @Autowired Tables tables;

    protected abstract String strategy();

    IvfBuild build() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void builtOnce() {
        if (!tables.exists(build().table())) build().build();
    }

    @Test
    void findsTheTrueNearestNeighboursThroughTheIndex() {
        var plan = explain.plan(build().nearest(points.query(1).vector(), K));
        var result = recall.of(points.queries(), K, q -> build().nearest(q.vector(), K));

        assertThat(plan.indexes()).as("plan %s", plan).containsExactly(build().index());
        assertThat(result.mean()).as("recall@%d: %s", K, result).isGreaterThanOrEqualTo(0.95);
    }

    @Test
    void takesLessSpaceThanTheHnswGraph() {
        assertThat(points.bytes(build().index())).isLessThan(points.bytes("points_embedding_hnsw"));
    }
}
