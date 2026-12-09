package com.engineeringwithspringboot.postgres.posts;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.db.Explain;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PostgresIntegrationTest
public abstract class NearbyPostsContractTest {

    static final double FIVE_KM = 5_000;

    @Autowired Map<String, NearbyPosts> strategies;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void findsThePostsWithinFiveKilometres() {
        var query = strategies.get(strategy()).within(PostsData.SF_LAT, PostsData.SF_LON, FIVE_KM);
        var ids = explain.statement(query).query(Long.class).list();

        // PostsData plants 1000101..1000110 within 2.2 km, and 1000111..1000120 at 7.8 km or more.
        assertThat(ids).containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1000101, 1000110).boxed().toList());
    }

    @Test
    void usesTheSpatialIndex() {
        var plan = explain.plan(strategies.get(strategy()).within(PostsData.SF_LAT, PostsData.SF_LON, FIVE_KM));

        assertThat(plan.indexes()).as("plan: %s", plan).contains("posts_location_idx");
        assertThat(plan.nodes()).as("plan: %s", plan).doesNotContain("Seq Scan");
    }
}
