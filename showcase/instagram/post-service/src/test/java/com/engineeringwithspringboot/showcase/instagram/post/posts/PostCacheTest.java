package com.engineeringwithspringboot.showcase.instagram.post.posts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.instagram.post.PostProperties;
import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import com.engineeringwithspringboot.showcase.instagram.post.support.Redis;
import com.engineeringwithspringboot.showcase.instagram.post.support.Slowly;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

/** Three copies that nothing depends on. The test does what the job does every second: {@code connect}. */
@ExtendWith(OutputCaptureExtension.class)
class PostCacheTest extends PostTest {

    private static List<Redis> servers;

    @Autowired
    private PostTable table;
    @Autowired
    private JsonMapper json;
    private PostCache cache;

    @BeforeAll
    static void start() {
        servers = Redis.own();
    }

    @AfterAll
    static void stop() {
        servers.forEach(Redis::stop);
    }

    @BeforeEach
    void connectAll() {
        cache = cache(Redis.nodes(servers));
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            cache.connect();
            return servers.stream().allMatch(Redis::isUsed);
        });
    }

    @AfterEach
    void close() {
        cache.close();
    }

    @Test
    void aPostIsSoonOnAllThreeAndReadsAreSpread() {
        var post = post();
        var first = cache.read(List.of(post));
        assertThat(first.cache().hits()).isZero();
        assertThat(first.cache().loaded()).isEqualTo(1);
        assertThat(first.facts().getFirst().text()).isEqualTo("Cache server " + first.cache().node() + " of 3: 0 posts found, 1 from DynamoDB");

        var nodes = new HashSet<Integer>();
        int loaded = 1;
        for (int i = 0; i < 60; i++) {
            var read = cache.read(List.of(post));
            assertThat(read.posts()).isEqualTo(first.posts());
            nodes.add(read.cache().node());
            loaded += read.cache().loaded();
        }
        assertThat(nodes).containsExactlyInAnyOrder(1, 2, 3);
        assertThat(loaded).as("once for each server").isEqualTo(3);
        assertThat(servers).allSatisfy(redis -> assertThat(redis.commands().pttl("post:" + post)).isBetween(1L, 60_000L));
    }

    /** Another release's, say. */
    @Test
    void aCopyThatCannotBeReadIsAMiss() {
        var post = post();
        for (var nonsense : List.of("nonsense", "{}", "{\"id\":\"" + post + "\",\"authorId\":\"ben\"}")) {
            servers.forEach(redis -> redis.commands().set("post:" + post, nonsense));
            var read = cache.read(List.of(post));
            assertThat(read.posts()).singleElement().satisfies(p -> assertThat(p.width()).isEqualTo(1080));
            assertThat(read.cache().loaded()).isEqualTo(1);
        }
    }

    @Test
    void onePostIsThereAndOneIsNot() {
        var there = post();
        var never = Ids.timed(Instant.now());
        assertThat(cache.read(List.of(never, there)).posts()).singleElement().satisfies(p -> assertThat(p.id()).isEqualTo(there));
        assertThat(servers).allSatisfy(redis -> assertThat(redis.commands().exists("post:" + never)).as("it could come into being").isZero());
    }

    @Test
    void oneServerStandsStill(CapturedOutput output) {
        broken(output, Redis::pause, Redis::goOn);
    }

    @Test
    void oneServerIsKilled(CapturedOutput output) {
        broken(output, Redis::kill, Redis::start);
    }

    private interface Act {
        void on(Redis redis);
    }

    private void broken(CapturedOutput output, Act breaks, Act mends) {
        var post = post();
        breaks.on(servers.getFirst());
        try {
            for (int i = 0; i < 30; i++) {
                var began = System.nanoTime();
                var read = cache.read(List.of(post));
                assertThat(read.posts()).hasSize(1);
                assertThat(Objects.equals(read.cache().node(), 1)).isFalse();
                if (read.cache().node() == null) {
                    assertThat(read.facts().getFirst().text()).isEqualTo("No cache: 1 post from DynamoDB");
                }
                assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(1));
                if (i % 10 == 9) {
                    cache.connect();
                }
            }
            assertThat(output.getAll().split("Redis at 127.0.0.1:[0-9]+ isn't answering", -1)).as("one line").hasSize(2);
        } finally {
            mends.on(servers.getFirst());
        }
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            cache.connect();
            return Objects.equals(cache.read(List.of(post)).cache().node(), 1);
        });
        await("back, after a while without a failure").atMost(Duration.ofSeconds(20)).until(() -> {
            cache.connect();
            return output.getAll().matches("(?s).*Redis at 127.0.0.1:[0-9]+ is back.*");
        });
    }

    /** The first one of a cold JVM takes longer than a command may. Redis is there, so the log mustn't say that it isn't. */
    @Test
    void aSlowHandshakeIsNoOutage(CapturedOutput output) throws IOException {
        try (var slow = new Slowly(servers.getFirst().port(), Duration.ofMillis(600))) {
            var alone = cache(slow.address());
            try {
                alone.connect();
                assertThat(output.getAll()).doesNotContain("isn't answering");
                assertThat(alone.read(List.of(post())).cache().node()).isEqualTo(1);
            } finally {
                alone.close();
            }
        }
    }

    /** That it may take its time is the job's affair: readers go to DynamoDB meanwhile. */
    @Test
    void nobodyWaitsForOneThatAcceptsAndSaysNothing() throws Exception {
        var post = post();
        try (var silent = new Slowly(servers.getFirst().port(), null)) {
            var alone = cache(silent.address());
            var job = Thread.startVirtualThread(alone::connect);
            try {
                int reads = 0;
                while (job.isAlive()) {
                    var began = System.nanoTime();
                    assertThat(alone.read(List.of(post)).cache()).isEqualTo(new PostCache.Source(null, 0, 1));
                    assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(1));
                    reads++;
                }
                assertThat(reads).as("while it was connecting").isGreaterThan(1);
            } finally {
                job.join(Duration.ofSeconds(5));
                alone.close();
            }
        }
    }

    /** The limit for a command is still its own once the handshake is over. */
    @Test
    void aCommandKeepsItsLimit() {
        var node = servers.getFirst();
        var post = post();
        var alone = cache("127.0.0.1:" + node.port());
        try {
            alone.connect();
            assertThat(alone.read(List.of(post)).cache().node()).isEqualTo(1);
            node.pause();
            try {
                var began = System.nanoTime();
                assertThat(alone.read(List.of(post)).cache().node()).isNull();
                assertThat(Duration.ofNanos(System.nanoTime() - began)).isBetween(Duration.ofMillis(150), Duration.ofSeconds(1));
            } finally {
                node.goOn();
            }
        } finally {
            alone.close();
        }
    }

    @Test
    void withoutAnyItGoesOn() {
        var alone = cache("127.0.0.1:1,127.0.0.1:1,no-such-host.invalid:1");
        try {
            alone.connect();
            var read = alone.read(List.of(post()));
            assertThat(read.posts()).hasSize(1);
            assertThat(read.cache()).isEqualTo(new PostCache.Source(null, 0, 1));
        } finally {
            alone.close();
        }
    }

    private PostCache cache(String nodes) {
        return new PostCache(table, json, new PostProperties("", new PostProperties.Redis(List.of(nodes.split(",")), false, "post", Redis.PASSWORD,
                Duration.ofMillis(200)), null, null, URI.create("http://edge"), null));
    }

    private String post() {
        var id = Ids.timed(Instant.now());
        dynamoDb.putItem(b -> b.tableName("posts").item(table.row(id, ben.id(), "", Kind.PHOTO, Posts.photo(), "74784566-a7e2-847d-a22d-52f383469a75")));
        return id;
    }
}
