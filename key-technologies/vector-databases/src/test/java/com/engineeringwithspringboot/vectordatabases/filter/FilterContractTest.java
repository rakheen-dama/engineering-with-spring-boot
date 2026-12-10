package com.engineeringwithspringboot.vectordatabases.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.vectordatabases.VectorIntegrationTest;
import com.engineeringwithspringboot.vectordatabases.db.Explain;
import com.engineeringwithspringboot.vectordatabases.points.Points;
import com.engineeringwithspringboot.vectordatabases.points.Recall;
import com.engineeringwithspringboot.vectordatabases.points.Tables;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 5: "the 10 nearest that seller s sells" must return 10 rows when the seller has 100, the true 10, and touch
 * a small part of the table. The sellers are chosen to sell something far from what the shopper asked for: their
 * cluster is 50 away from the query's.
 */
@VectorIntegrationTest
public abstract class FilterContractTest {

    static final int K = 10;

    @Autowired Map<String, FilteredSearch> strategies;
    @Autowired Points points;
    @Autowired Recall recall;
    @Autowired Explain explain;
    @Autowired Tables tables;

    protected abstract String strategy();

    FilteredSearch search() {
        return strategies.get(strategy());
    }

    /** Sellers are numbered so that seller % 100 is their cluster; pick one half the clusters away. */
    static int sellerFarFrom(Points.QueryPoint q) {
        return 300 + (q.cluster() + 50) % 100;
    }

    List<Points.QueryPoint> queries() {
        return points.queries().subList(0, 20);
    }

    @BeforeEach
    void builtOnce() {
        if (!tables.exists(search().table())) search().build();
    }

    @Test
    void returnsTheSellersTrueNearestNeighbours() {
        var result = recall.of(queries(), K, q -> search().nearest(q.vector(), sellerFarFrom(q), K));

        assertThat(result.returned()).as("rows returned per query: %s", result).isEqualTo(K);
        assertThat(result.mean()).as("recall@%d: %s", K, result).isGreaterThanOrEqualTo(0.95);
    }

    @Test
    void readsAFractionOfTheTable() {
        var q = points.query(1);
        var plan = explain.plan(search().nearest(q.vector(), sellerFarFrom(q), K));

        assertThat(plan.sharedBlocks()).as("plan %s", plan).isLessThanOrEqualTo(points.pages(search().table()) / 10);
    }
}
