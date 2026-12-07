package com.engineeringwithspringboot.scalingwrites.reshard;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesIntegrationTest;
import com.engineeringwithspringboot.scalingwrites.sharding.ReshardStrategy;
import com.engineeringwithspringboot.scalingwrites.sharding.ShardedPosts;
import com.engineeringwithspringboot.scalingwrites.sharding.Shards;
import com.engineeringwithspringboot.scalingwrites.sharding.Slots;
import com.engineeringwithspringboot.scalingwrites.sharding.Topology;
import com.engineeringwithspringboot.scalingwrites.sharding.User;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7. Grow from 4 shards to 8 while writers create posts and like them and readers read
 * them, all the time. Afterwards, from the shard databases themselves:
 * <ul>
 *   <li>no read ever missed a post that existed;</li>
 *   <li>every post is stored exactly once, on the shard the slot map says owns it;</li>
 *   <li>every acknowledged like is counted, exactly once.</li>
 * </ul>
 */
@ScalingWritesIntegrationTest
public abstract class ReshardContractTest {

    static final int FROM = 4;
    static final int TO = 8;
    static final int USERS = 400;
    static final int POSTS_PER_USER = 5;
    static final int WRITERS = 4;
    static final int READERS = 4;

    @Autowired
    Map<String, ReshardStrategy> strategies;

    @Autowired
    ShardedPosts posts;

    @Autowired
    Topology topology;

    @Autowired
    Shards shards;

    protected abstract String strategyKey();

    @BeforeEach
    void fourEmptyShards() {
        topology.reset(FROM);
        posts.deleteAll();
    }

    @Test
    void reshardingUnderLoad_neverHidesAPost_andLosesNoLike() throws Exception {
        var ids = new CopyOnWriteArrayList<Long>();
        var acknowledgedLikes = new ConcurrentHashMap<Long, AtomicLong>();
        for (int u = 0; u < USERS; u++) {
            var user = new User(u, "ZA");
            for (int p = 0; p < POSTS_PER_USER; p++) ids.add(posts.create(user, "post " + p));
        }

        var stop = new AtomicBoolean();
        var misses = new AtomicLong();
        var reads = new AtomicLong();
        try (var load = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int w = 0; w < WRITERS; w++) {
                load.submit(() -> {
                    var random = ThreadLocalRandom.current();
                    while (!stop.get()) {
                        if (random.nextInt(10) == 0) {
                            ids.add(posts.create(new User(random.nextInt(USERS), "ZA"), "new post"));
                        } else {
                            long id = ids.get(random.nextInt(ids.size()));
                            if (posts.like(id)) acknowledgedLikes.computeIfAbsent(id, _ -> new AtomicLong()).incrementAndGet();
                        }
                    }
                    return null;
                });
            }
            for (int r = 0; r < READERS; r++) {
                load.submit(() -> {
                    var random = ThreadLocalRandom.current();
                    while (!stop.get()) {
                        reads.incrementAndGet();
                        if (posts.find(ids.get(random.nextInt(ids.size()))).isEmpty()) misses.incrementAndGet();
                    }
                    return null;
                });
            }
            Thread.sleep(200);                      // let the load get going
            strategies.get(strategyKey()).reshard(TO);
            Thread.sleep(200);                      // and keep it going on the new layout
            stop.set(true);
        }

        var stored = storedPosts();
        System.out.printf("[%s] %d posts, %d reads, %d misses%n", strategyKey(), ids.size(), reads.get(), misses.get());

        var softly = new SoftAssertions();
        softly.assertThat(misses.get()).as("reads (of %d) that missed a post that existed", reads.get()).isZero();
        var wrongPlace = new ArrayList<Long>();
        var wrongCount = new ArrayList<Long>();
        for (long id : ids) {
            var copies = stored.getOrDefault(id, List.of());
            int home = topology.ownerOf(Slots.ofPostId(id));
            if (copies.size() != 1 || copies.getFirst().shard() != home) wrongPlace.add(id);
            else if (copies.getFirst().likes() != acknowledgedLikes.getOrDefault(id, new AtomicLong()).get()) wrongCount.add(id);
        }
        softly.assertThat(wrongPlace).as("posts not stored exactly once, on their home shard").isEmpty();
        softly.assertThat(wrongCount).as("posts whose like count differs from the likes acknowledged").isEmpty();
        softly.assertAll();
    }

    private record Copy(int shard, long likes) {
    }

    private Map<Long, List<Copy>> storedPosts() {
        var stored = new HashMap<Long, List<Copy>>();
        for (int shard = 0; shard < TO; shard++) {
            int s = shard;
            shards.jdbc(shard).sql("SELECT id, like_count FROM posts")
                    .query((rs, _) -> stored.computeIfAbsent(rs.getLong(1), _ -> new ArrayList<>()).add(new Copy(s, rs.getLong(2))))
                    .list();
        }
        return stored;
    }
}
