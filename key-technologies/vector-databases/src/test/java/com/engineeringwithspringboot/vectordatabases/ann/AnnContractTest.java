package com.engineeringwithspringboot.vectordatabases.ann;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import com.engineeringwithspringboot.vectordatabases.points.Recall;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 2: nearest neighbours among 100,000 vectors, without reading all 100,000. Postgres reports the pages a query
 * touched; a search may touch at most 10% of the table's pages, and still find 95% of the true 10 nearest. (HNSW reads
 * about 950-1,200 pages at hnsw.ef_search 100, depending on the build: pgvector's parallel builds are not deterministic. Exact search reads 20,000.)
 */
@VectorIntegrationTest
public abstract class AnnContractTest {

    static final int K = 10;
    static final double MAX_PAGE_SHARE = 0.10;
    static final double MIN_RECALL = 0.95;

    @Autowired Map<String, NearestPoints> strategies;
    @Autowired Points points;
    @Autowired Recall recall;
    @Autowired Explain explain;

    protected abstract String strategy();

    NearestPoints search() {
        return strategies.get(strategy());
    }

    @Test
    void readsAFractionOfTheTable() {
        long pages = points.pages(search().table());
        for (int qid : new int[] {1, 50, 100}) {
            var plan = explain.plan(search().nearest(points.query(qid).vector(), K));

            assertThat(plan.sharedBlocks()).as("pages read of %d, plan %s", pages, plan)
                    .isLessThanOrEqualTo((long) (pages * MAX_PAGE_SHARE));
        }
    }

    @Test
    void findsTheTrueNearestNeighbours() {
        var result = recall.of(points.queries(), K, q -> search().nearest(q.vector(), K));

        assertThat(result.mean()).as("recall@%d: %s", K, result).isGreaterThanOrEqualTo(MIN_RECALL);
    }
}
