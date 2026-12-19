package com.engineeringwithspringboot.newsfeed.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.CacheNodes;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Episode 10: one post that everybody reads. Its reads must be spread over the cache nodes, and not reach DynamoDB. */
abstract class ViralPostContract extends SystemTest {

    private static final int READS = 600;

    /** posts.cache */
    abstract String cache();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.POSTS, "posts.cache", cache()).set(Service.POSTS, "posts.staleness", "10m");
    }

    @Test
    void noNodeTakesMostOfTheReadsAndTheTableHardlyAny() {
        activeReader("ada", "bob");
        var id = post("bob", "did you see this?");
        eventually("copied", () -> stored("ada").contains(id), true);

        var before = system.requests();
        CacheNodes.resetCounts();
        for (int i = 0; i < READS; i++) {
            assertThat(top("ada", 1)).containsExactly("did you see this?");
        }
        long table = system.requestsSince(before).getOrDefault("BatchGetItem posts", 0L);
        var nodes = CacheNodes.reads();
        System.out.printf("episode 10, %s: %d reads of one post: %d from DynamoDB, %s from the cache nodes%n", cache(),
                READS, table, Arrays.toString(nodes));
        assertThat(table).as("reads of the posts table").isLessThanOrEqualTo(nodes.length);
        assertThat(Arrays.stream(nodes).max().orElseThrow()).as("reads of the busiest node")
                .isLessThanOrEqualTo(READS * 45 / 100);
    }
}
