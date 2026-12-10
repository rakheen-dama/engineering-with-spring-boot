package com.engineeringwithspringboot.vectordatabases.shape;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 3, why the ❌ queries return the right rows: for unit vectors, |a - b|^2 = 2 - 2 a.b, so Euclidean distance,
 * cosine distance and (negative) inner product all rank neighbours the same. Which metric matters less than using the
 * one the index was built for. (Embedding models that do not normalise their output make the choice matter.)
 */
@VectorIntegrationTest
class MetricsTest {

    @Autowired Points points;
    @Autowired Explain explain;

    @ParameterizedTest
    @ValueSource(ints = {1, 42, 99})
    void unitVectorsRankTheSameUnderEveryMetric(int qid) {
        var q = points.query(qid).vector();

        var cosine = explain.ids(Query.of("SELECT id FROM points_flat ORDER BY embedding <=> ?::vector LIMIT 10", q));
        var euclidean = explain.ids(Query.of("SELECT id FROM points_flat ORDER BY embedding <-> ?::vector LIMIT 10", q));
        var innerProduct = explain.ids(Query.of("SELECT id FROM points_flat ORDER BY embedding <#> ?::vector LIMIT 10", q));

        assertThat(euclidean).isEqualTo(cosine);
        assertThat(innerProduct).isEqualTo(cosine);
    }
}
