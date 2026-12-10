package com.engineeringwithspringboot.vectordatabases.dedup;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.db.Query;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 9b: the duplicate check runs on every new listing, so it must be cheap when the answer is "none": at most 10%
 * of the table's pages. And it must find the duplicate when there is one: a listing that is already in the table.
 */
@VectorIntegrationTest
public abstract class DedupContractTest {

    static final double MAX_DISTANCE = 0.05;
    static final int K = 5;

    @Autowired Map<String, NearDuplicates> strategies;
    @Autowired Points points;
    @Autowired Explain explain;
    @Autowired JdbcClient jdbc;

    protected abstract String strategy();

    NearDuplicates check() {
        return strategies.get(strategy());
    }

    @Test
    void findsTheListingThatIsAlreadyThere() {
        var existing = jdbc.sql("SELECT embedding::text FROM points WHERE id = 4242").query(String.class).single();

        assertThat(explain.ids(check().within(existing, MAX_DISTANCE, K))).containsExactly(4242L);
    }

    @Test
    void isCheapWhenThereIsNoDuplicate() {
        long pages = points.pages("points");
        for (int qid : new int[] {1, 50, 100}) {
            var vector = points.query(qid).vector();
            var plan = explain.plan(check().within(vector, MAX_DISTANCE, K));

            assertThat(explain.ids(check().within(vector, MAX_DISTANCE, K))).isEqualTo(explain.ids(
                    Query.of("SELECT id FROM points_flat WHERE embedding <=> ?::vector < ? ORDER BY embedding <=> ?::vector LIMIT ?",
                            vector, MAX_DISTANCE, vector, K)));
            assertThat(plan.sharedBlocks()).as("pages read of %d, plan %s", pages, plan).isLessThanOrEqualTo(pages / 10);
        }
    }
}
