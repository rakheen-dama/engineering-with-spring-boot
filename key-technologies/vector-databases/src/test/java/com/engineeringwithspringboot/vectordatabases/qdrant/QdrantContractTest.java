package com.engineeringwithspringboot.vectordatabases.qdrant;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.db.Vectors;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import java.util.HashSet;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 10: episode 5's question asked of Qdrant. For a seller far from the query, return k points, 95% of them the
 * true nearest (Qdrant's own exact search is the truth), and evaluate the filter without reading point payloads from
 * storage: Qdrant reports the bytes it read.
 */
@VectorIntegrationTest
public abstract class QdrantContractTest {

    static final int K = 10;
    /** 1 KB: a few payloads at most, against ~3 MB for reading every point's. */
    static final long MAX_PAYLOAD_BYTES = 1024;

    @Autowired Map<String, SellerSearch> strategies;
    @Autowired QdrantPoints qdrant;
    @Autowired Points points;

    protected abstract String strategy();

    SellerSearch search() {
        return strategies.get(strategy());
    }

    static int sellerFarFrom(Points.QueryPoint q) {
        return 300 + (q.cluster() + 50) % 100;
    }

    @BeforeEach
    void loadedOnce() {
        if (!qdrant.exists(search().collection())) qdrant.load(search().collection(), search().indexSeller());
    }

    @Test
    void returnsTheSellersTrueNearestNeighbours() {
        double recall = 0, returned = 0;
        var queries = points.queries().subList(0, 20);
        for (var q : queries) {
            var vector = Vectors.parse(q.vector());
            var found = qdrant.nearest(search().collection(), vector, sellerFarFrom(q), K, false).ids();
            var truth = new HashSet<>(qdrant.nearest(search().collection(), vector, sellerFarFrom(q), K, true).ids());
            recall += found.stream().filter(truth::contains).count() / (double) K;
            returned += found.size();
        }

        assertThat(returned / queries.size()).as("points returned per query").isEqualTo(K);
        assertThat(recall / queries.size()).as("recall@%d", K).isGreaterThanOrEqualTo(0.95);
    }

    @Test
    void evaluatesTheFilterWithoutReadingEveryPayload() {
        var q = points.query(1);
        var result = qdrant.nearest(search().collection(), Vectors.parse(q.vector()), sellerFarFrom(q), K, false);

        assertThat(result.payloadBytesRead()).as("payload bytes Qdrant read: %s", result)
                .isLessThanOrEqualTo(MAX_PAYLOAD_BYTES);
    }
}
