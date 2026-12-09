package com.engineeringwithspringboot.postgres.posts;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.postgres.PostgresIntegrationTest;
import com.engineeringwithspringboot.postgres.db.Explain;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@PostgresIntegrationTest
public abstract class TaggedVideosContractTest {

    @Autowired Map<String, TaggedVideos> strategies;
    @Autowired Explain explain;

    protected abstract String strategy();

    @Test
    void findsEveryCodingVideo() {
        var ids = explain.statement(strategies.get(strategy()).videosTagged("coding")).query(Long.class).list();

        // PostsData: every 10th post is a video and every 7th is tagged #coding.
        var expected = LongStream.rangeClosed(1, PostsData.POSTS).filter(n -> n % 70 == 0).boxed().toList();
        assertThat(ids).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void usesTheGinIndex() {
        var plan = explain.plan(strategies.get(strategy()).videosTagged("coding"));

        assertThat(plan.indexes()).as("plan: %s", plan).contains("posts_metadata_idx");
        assertThat(plan.nodes()).as("plan: %s", plan).doesNotContain("Seq Scan");
    }
}
