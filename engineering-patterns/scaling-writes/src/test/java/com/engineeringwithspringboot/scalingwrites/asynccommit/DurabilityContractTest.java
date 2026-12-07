package com.engineeringwithspringboot.scalingwrites.asynccommit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.Race;
import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.PostCatalog;
import java.time.Duration;
import java.util.List;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 4b. A like the client was told is stored must survive the database server being
 * killed: SIGKILL, no shutdown, no last flush, the way a crash or the OOM killer ends it.
 *
 * <p>This contract kills its own Postgres ({@link KillablePostgres}), not the Spring context's
 * that every other contract shares, so it has no Spring context: each subclass wires its
 * strategy by hand.
 */
public abstract class DurabilityContractTest {

    static final int POSTS = 10;
    static final int LIKES = 1_000;

    private KillablePostgres postgres;

    /** The {@code ?strategy=} key, for the printed measurements. */
    protected abstract String strategyKey();

    /** The strategy under test, wired to this test's own database. */
    protected abstract EngagementStrategy strategy(DataSource dataSource);

    @BeforeEach
    void startPostgres() {
        postgres = new KillablePostgres().start();
    }

    @AfterEach
    void stopPostgres() {
        postgres.close();
    }

    @Test
    void everyAcknowledgedLike_survivesTheServerBeingKilled() throws Exception {
        var posts = createPosts();
        var strategy = strategy(postgres.dataSource());

        // Start right after the WAL writer has run, so all 1,000 likes fall inside one
        // wal_writer_delay. That is the widest window the docs describe, every time, instead of
        // whatever part of it a random start would catch.
        long writtenBefore = postgres.wal().written();
        strategy.like(posts.getFirst());
        await().atMost(Duration.ofSeconds(15)).alias("the WAL writer wrote the first like")
                .until(() -> postgres.wal().written() > writtenBefore);

        var outcomes = Race.run(LIKES, i -> strategy.like(posts.get(i % POSTS)));
        assertThat(Race.failures(outcomes)).as("likes rejected").isZero();
        long acknowledged = 1 + Race.values(outcomes).size();

        var wal = postgres.wal();
        postgres.killAndRestart();
        long counted = counted(posts);

        System.out.printf("[%s] %,d likes acknowledged, %,d counted after kill -9; %,d WAL bytes were only in memory%n",
                strategyKey(), acknowledged, counted, wal.unwritten());
        assertThat(counted).as("acknowledged likes counted after the server was killed").isEqualTo(acknowledged);
    }

    /** No crash: every like is there. Also prints what each like cost in WAL fsyncs. */
    @Test
    void withoutACrash_everyLikeIsCounted() throws Exception {
        var posts = createPosts();
        var strategy = strategy(postgres.dataSource());
        long fsyncsBefore = postgres.walFsyncs();

        var outcomes = Race.run(LIKES, i -> strategy.like(posts.get(i % POSTS)));
        assertThat(Race.failures(outcomes)).as("likes rejected").isZero();

        long fsyncs = postgres.walFsyncs() - fsyncsBefore;
        System.out.printf("[%s] %,d likes cost %,d WAL fsyncs (%.2f per like)%n",
                strategyKey(), LIKES, fsyncs, (double) fsyncs / LIKES);
        assertThat(counted(posts)).as("likes counted").isEqualTo(LIKES);
    }

    private List<Long> createPosts() {
        var catalog = new PostCatalog(JdbcClient.create(postgres.dataSource()));
        return LongStream.range(0, POSTS).mapToObj(i -> catalog.create(1_000 + i, "A post")).toList();
    }

    /** Read through a fresh strategy: after a restart, the old one's pool points at a dead server. */
    private long counted(List<Long> posts) {
        var strategy = strategy(postgres.dataSource());
        return posts.stream().mapToLong(strategy::likes).sum();
    }
}
