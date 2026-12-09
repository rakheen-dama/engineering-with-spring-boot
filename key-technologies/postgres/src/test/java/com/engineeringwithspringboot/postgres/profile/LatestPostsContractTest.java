package com.engineeringwithspringboot.postgres.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.db.Explain;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PostgresIntegrationTest
public abstract class LatestPostsContractTest {

    static final long USER = 42;
    /** 20 rows from the table, plus a few index pages to find them. A Seq Scan reads the whole table. */
    static final long MAX_BUFFERS = 30;

    @Autowired Map<String, LatestPosts> strategies;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void returnsTheTwentyNewestPostsOfTheUser() {
        var ids = explain.statement(strategies.get(strategy()).latest(USER)).query((rs, _) -> rs.getLong("id")).list();

        assertThat(ids).containsExactlyElementsOf(newestPostIdsOf(USER));
    }

    @Test
    void readsOnlyWhatItReturns() {
        var plan = explain.plan(strategies.get(strategy()).latest(USER));

        assertThat(plan.nodes()).as("plan: %s", plan).doesNotContain("Seq Scan", "Sort");
        assertThat(plan.sharedBlocks()).as("buffers read; plan: %s", plan).isLessThanOrEqualTo(MAX_BUFFERS);
    }

    /** ProfileData gives post n to user 1 + n % 2000, n minutes after 2026-01-01: the newest have the largest n. */
    static List<Long> newestPostIdsOf(long user) {
        long last = ProfileData.POSTS - (ProfileData.POSTS - (user - 1)) % ProfileData.USERS;
        return LongStream.iterate(last, n -> n - ProfileData.USERS).limit(LatestPosts.LIMIT).boxed().toList();
    }
}
