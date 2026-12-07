package com.engineeringwithspringboot.scalingwrites.placement;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.scalingwrites.PgStats;
import com.engineeringwithspringboot.scalingwrites.ScalingWritesIntegrationTest;
import com.engineeringwithspringboot.scalingwrites.sharding.PlacementStrategy;
import com.engineeringwithspringboot.scalingwrites.sharding.ShardedPosts;
import com.engineeringwithspringboot.scalingwrites.sharding.ShardedPosts.NewPost;
import com.engineeringwithspringboot.scalingwrites.sharding.Shards;
import com.engineeringwithspringboot.scalingwrites.sharding.User;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 6. 1,000 users from a realistic mix of countries write 2-6 posts each onto 4 shards.
 * <ul>
 *   <li>No shard may hold more than 1.25x the average number of posts (flat is good).</li>
 *   <li>Reading one user's posts must return all of them, and read one shard only. The number
 *       of table scans comes from each shard's own statistics.</li>
 * </ul>
 */
@ScalingWritesIntegrationTest
public abstract class PlacementContractTest {

    static final int SHARDS = 4;
    static final int USERS = 1_000;
    static final int READS = 50;
    static final double MAX_IMBALANCE = 1.25;

    /** Rough shares of a global user base: a few countries are most of it. */
    static final Map<String, Integer> COUNTRY_WEIGHTS = Map.of(
            "IN", 30, "US", 20, "BR", 12, "ID", 10, "NG", 8,
            "DE", 6, "JP", 6, "ZA", 4, "AU", 3, "NZ", 1);

    @Autowired
    Map<String, PlacementStrategy> placements;

    @Autowired
    ShardedPosts posts;

    @Autowired
    Shards shards;

    protected abstract String placementKey();

    @BeforeEach
    void emptyShards() {
        posts.deleteAll();
    }

    @Test
    void writesSpreadEvenly_andAUsersPostsAreReadFromOneShard() {
        var placement = placements.get(placementKey());
        var random = new Random(42);
        var users = IntStream.range(0, USERS).mapToObj(i -> new User(i, country(random))).toList();
        var requests = new ArrayList<NewPost>();
        var expected = new HashMap<Long, Integer>();
        for (var user : users) {
            int count = 2 + random.nextInt(5);
            expected.put(user.id(), count);
            for (int p = 0; p < count; p++) requests.add(new NewPost(user, "post " + p + " by " + user.id()));
        }
        posts.createAll(placement, SHARDS, requests);

        var rows = posts.rowsPerShard();
        double mean = requests.size() / (double) SHARDS;
        long busiest = IntStream.range(0, SHARDS).mapToLong(rows::get).max().orElseThrow();
        System.out.printf("[%s] posts per shard %s%n", placementKey(), rows);

        var readers = users.subList(0, READS);
        var before = scans();
        var read = readers.stream().map(user -> posts.postsByUser(placement, SHARDS, user)).toList();
        long scans = scans() - before;

        var softly = new SoftAssertions();
        softly.assertThat(busiest / mean)
                .as("busiest shard vs the average (posts per shard: %s)", rows)
                .isLessThanOrEqualTo(MAX_IMBALANCE);
        for (int i = 0; i < READS; i++) {
            var user = readers.get(i);
            softly.assertThat(read.get(i)).as("posts read for user %d", user.id())
                    .hasSize(expected.get(user.id()))
                    .allSatisfy(post -> assertThat(post.userId()).isEqualTo(user.id()));
        }
        softly.assertThat(scans)
                .as("shard reads for %d 'posts by user' requests", READS)
                .isLessThanOrEqualTo(READS);
        softly.assertAll();
    }

    private long scans() {
        return IntStream.range(0, SHARDS).mapToLong(s -> PgStats.take(shards.dataSource(s)).scans()).sum();
    }

    private static String country(Random random) {
        int total = COUNTRY_WEIGHTS.values().stream().mapToInt(Integer::intValue).sum();
        int pick = random.nextInt(total);
        for (var e : COUNTRY_WEIGHTS.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            pick -= e.getValue();
            if (pick < 0) return e.getKey();
        }
        throw new IllegalStateException();
    }
}
