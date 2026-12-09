package com.engineeringwithspringboot.postgres.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.db.Explain;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 2: what the covering index buys over the composite one, and what it costs. */
@PostgresIntegrationTest
class IndexOnlyScanTest {

    @Autowired Explain explain;
    @Autowired JdbcClient jdbc;

    @Test
    void theCompositeIndexStillVisitsTheTableOncePerRow() {
        var plan = explain.plan(new Composite().latest(LatestPostsContractTest.USER));

        assertThat(plan.nodes()).as("plan: %s", plan).contains("Index Scan");
        assertThat(plan.sharedBlocks()).as("plan: %s", plan).isGreaterThanOrEqualTo(LatestPosts.LIMIT);
    }

    @Test
    void theCoveringIndexAnswersWithoutTouchingTheTable() {
        var plan = explain.plan(new Covering().latest(LatestPostsContractTest.USER));

        assertThat(plan.nodes()).as("plan: %s", plan).contains("Index Only Scan");
        assertThat(plan.heapFetches()).as("rows looked up in the table; plan: %s", plan).isZero();
        assertThat(plan.sharedBlocks()).as("plan: %s", plan).isLessThan(LatestPosts.LIMIT);
    }

    @Test
    void theCoveringIndexIsBigger() {
        long composite = size("profile_posts_composite_user_created");
        long covering = size("profile_posts_covering_user_created");

        assertThat(covering).as("covering %d bytes vs composite %d bytes", covering, composite).isGreaterThan(composite);
    }

    private long size(String index) {
        return jdbc.sql("SELECT pg_relation_size(?::regclass)").param(index).query(Long.class).single();
    }
}
