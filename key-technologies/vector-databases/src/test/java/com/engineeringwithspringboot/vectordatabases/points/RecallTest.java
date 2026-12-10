package com.engineeringwithspringboot.vectordatabases.points;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.db.Query;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The truth every recall figure is measured against must never come from the index it is judging. Here the search
 * is episode 5's filtered HNSW query, which finds few of the true neighbours; its truth, computed on the same table
 * with index scans off, must equal the truth from {@code points_flat}, which has no vector index at all.
 */
@VectorIntegrationTest
class RecallTest {

    static final int K = 10;

    @Autowired Points points;
    @Autowired Recall recall;

    static Query filtered(String table, Points.QueryPoint q) {
        return Query.of("SELECT id FROM %s WHERE seller = ? ORDER BY embedding <=> ?::vector LIMIT ?".formatted(table),
                300 + (q.cluster() + 50) % 100, q.vector(), K);
    }

    @Test
    void theExactAnswerIgnoresTheIndexEvenAfterTheDriverPreparesTheStatement() {
        var queries = points.queries().subList(0, 20);

        var againstItself = recall.of(queries, K, q -> filtered("points", q));
        var againstTheFlatTable = recall.of(queries, K, q -> filtered("points", q), q -> filtered("points_flat", q));

        assertThat(againstItself).isEqualTo(againstTheFlatTable);
    }
}
