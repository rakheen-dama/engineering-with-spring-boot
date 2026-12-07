package com.engineeringwithspringboot.scalingwrites.overload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.EngagementContractSupport;
import com.engineeringwithspringboot.scalingwrites.engagement.OverloadedException;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import com.engineeringwithspringboot.scalingwrites.shed.LagMonitor;
import com.engineeringwithspringboot.scalingwrites.support.DrainThrottle;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 5. Offer three times what the database can drain, for several seconds (the drain rate
 * is capped with the {@link DrainThrottle} demo knob). The backlog must stay bounded, views may
 * be shed (and before any like is refused), and every like is either counted or refused with a
 * 429. A like is never dropped silently.
 */
public abstract class OverloadContractTest extends EngagementContractSupport {

    static final int DRAIN_PER_SECOND = 500;
    static final int OFFERED_PER_10_MS = 15;     // 1,500 events/s: 3x the drain rate
    static final int SECONDS = 4;
    static final int POSTS = 20;
    static final long MAX_BACKLOG = 1_000;

    @Autowired
    DrainThrottle throttle;

    @Autowired
    LagMonitor lagMonitor;

    /** The topic the strategy queues to. */
    protected abstract String topic();

    private record Attempt(boolean like, long post, WriteResult result, Exception error, long at) {
    }

    @AfterEach
    void unthrottle() {
        throttle.off();
    }

    @Test
    void sustainedOverload_keepsTheBacklogBounded_andNeverDropsALikeSilently() throws Exception {
        var posts = createPosts(POSTS);
        var attempts = new ConcurrentLinkedQueue<Attempt>();
        var maxBacklog = new AtomicLong();
        var counter = new AtomicLong();

        throttle.limit(DRAIN_PER_SECOND);
        try (var senders = Executors.newVirtualThreadPerTaskExecutor();
             var clock = Executors.newScheduledThreadPool(2)) {
            clock.scheduleAtFixedRate(() -> {
                for (int i = 0; i < OFFERED_PER_10_MS; i++) {
                    long n = counter.getAndIncrement();
                    senders.submit(() -> attempts.add(attempt(n % 2 == 0, posts.get((int) (n % POSTS)))));
                }
            }, 0, 10, TimeUnit.MILLISECONDS);
            clock.scheduleAtFixedRate(() -> maxBacklog.accumulateAndGet(lagMonitor.measure(topic()), Math::max),
                    0, 50, TimeUnit.MILLISECONDS);
            Thread.sleep(SECONDS * 1_000L);
            clock.shutdownNow();
        }   // waits for in-flight sends
        throttle.off();

        var unexpected = attempts.stream()
                .filter(a -> a.error() != null && !(a.error() instanceof OverloadedException)).toList();
        assertThat(unexpected).as("writes that failed with something other than a 429").isEmpty();

        System.out.printf("[%s] offered %d, backlog peaked at %d%n", strategyKey(), attempts.size(), maxBacklog.get());
        assertThat(maxBacklog.get())
                .as("backlog peak (events accepted but not yet in Postgres) at 3x the drain rate")
                .isLessThanOrEqualTo(MAX_BACKLOG);

        long firstShed = first(attempts.stream().filter(a -> a.result() == WriteResult.SHED).toList());
        long firstRefusal = first(attempts.stream().filter(a -> a.error() != null).toList());
        assertThat(firstShed).as("views were shed before any like was refused").isLessThanOrEqualTo(firstRefusal);

        long acceptedLikes = attempts.stream().filter(a -> a.like() && a.result() == WriteResult.ACCEPTED).count();
        long acceptedViews = attempts.stream().filter(a -> !a.like() && a.result() == WriteResult.ACCEPTED).count();
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(sum(posts, true)).as("likes counted = likes accepted").isEqualTo(acceptedLikes);
            assertThat(sum(posts, false)).as("views counted = views accepted").isEqualTo(acceptedViews);
        });
    }

    private Attempt attempt(boolean like, long post) {
        try {
            var result = like ? strategy().like(post) : strategy().view(post);
            return new Attempt(like, post, result, null, System.nanoTime());
        } catch (Exception e) {
            return new Attempt(like, post, null, e, System.nanoTime());
        }
    }

    private long sum(List<Long> posts, boolean likes) {
        return posts.stream().mapToLong(p -> likes ? strategy().likes(p) : strategy().views(p)).sum();
    }

    private static long first(List<Attempt> attempts) {
        return attempts.stream().mapToLong(Attempt::at).min().orElse(Long.MAX_VALUE);
    }
}
