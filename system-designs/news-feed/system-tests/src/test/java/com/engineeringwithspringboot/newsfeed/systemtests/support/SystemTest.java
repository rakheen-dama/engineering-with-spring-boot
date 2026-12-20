package com.engineeringwithspringboot.newsfeed.systemtests.support;


import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.newsfeed.feed.PostRef;
import com.engineeringwithspringboot.newsfeed.feed.store.FeedStore;
import com.engineeringwithspringboot.newsfeed.feed.store.Readers;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/** One system per test class: {@link #configure} chooses the options, and the tests use it through the gateway. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    private final AtomicInteger markers = new AtomicInteger();

    protected SystemUnderTest system;
    protected Api api;
    protected final TestClock clock = new TestClock(Instant.parse("2026-12-19T09:00:00Z"));

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    @BeforeAll
    void startSystem() {
        var builder = SystemUnderTest.builder().bean(Service.POSTS, clock).bean(Service.FEED, clock);
        configure(builder);
        system = builder.start();
        api = new Api(system.uri(Service.GATEWAY));
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }

    /** A post, one second after the last one. */
    protected String post(String author, String content) {
        clock.advance(Duration.ofSeconds(1));
        return api.post(author, content);
    }

    /**
     * Has read their feed once, so from now on workers keep it up to date (episode 9). Without it, their first read
     * would build the feed from the posts themselves, and hide whatever the workers did wrong.
     */
    protected void activeReader(String user, String... followees) {
        for (var followee : followees) {
            api.follow(user, followee);
        }
        api.feed(user);
    }

    /** As many accounts as it says, "<prefix>0", "<prefix>1", ...: active readers who all follow {@code followee}. */
    protected List<String> audience(String prefix, int size, String followee) {
        var followers = IntStream.range(0, size).mapToObj(i -> prefix + i).toList();
        var readers = system.bean(Service.FEED, Readers.class);
        atOnce(followers, follower -> {
            readers.seen(follower);
            api.follow(follower, followee);
        });
        return followers;
    }

    protected static <T> void atOnce(List<T> inputs, Consumer<T> work) {
        try (var threads = Executors.newFixedThreadPool(16)) {
            var running = inputs.stream().map(input -> threads.submit(() -> work.accept(input))).toList();
            for (var task : running) {
                try {
                    task.get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    /** The texts of the newest {@code n} posts: no more than are stored, so this shows what the workers have done. */
    protected List<String> top(String user, int n) {
        return api.feed(user, n, null).texts();
    }

    /** What feed-service has stored for this reader, newest first: post ids. */
    protected List<String> stored(String user) {
        return system.bean(Service.FEED, FeedStore.class).page(user, null, 500).stream().map(PostRef::postId).toList();
    }

    /**
     * Waits until the workers have dealt with every follow and post made so far: the last of each, and then all queues
     * empty. Needs stored feeds and the backfill of episode 8.
     */
    protected void awaitWorkers() {
        var reader = "marker-reader-" + markers.incrementAndGet();
        var author = "marker-author-" + markers.get();
        var first = post(author, "there before the follow");
        api.feed(reader);
        api.follow(reader, author);
        within(Duration.ofSeconds(60), "the last follow is dealt with", () -> stored(reader).contains(first), true);
        var last = post(author, "marker");
        within(Duration.ofSeconds(60), "the last post is copied", () -> stored(reader).contains(last), true);
        awaitEmptyQueues();
    }

    protected void awaitEmptyQueues() {
        within(Duration.ofSeconds(60), "messages left", () -> Stream.of("feed-follows", "feed-fanout", "feed-fanout-chunks")
                .mapToInt(q -> Queue.messages(system.queue(q))).sum(), 0);
    }

    /** Waits (a little) until {@code actual} equals {@code expected}; the last value seen is in the message. */
    protected static <T> void eventually(String what, Supplier<T> actual, T expected) {
        within(Duration.ofSeconds(15), what, actual, expected);
    }

    protected static <T> void within(Duration limit, String what, Supplier<T> actual, T expected) {
        await().alias(what).atMost(limit).pollInterval(Duration.ofMillis(100)).ignoreExceptions()
                .untilAsserted(() -> assertThat(actual.get()).as(what).isEqualTo(expected));
    }
}
