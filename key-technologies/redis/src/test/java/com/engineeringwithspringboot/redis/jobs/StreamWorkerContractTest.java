package com.engineeringwithspringboot.redis.jobs;

import static com.engineeringwithspringboot.redis.jobs.StreamWorker.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Map;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Tests run with min-idle 300 ms (see {@code @RedisIntegrationTest}). */
@RedisIntegrationTest
public abstract class StreamWorkerContractTest {

    static final int JOBS = 10;

    @Autowired Map<String, StreamWorker> strategies;
    @Autowired RedisCommands<String, String> redis;

    protected abstract String strategy();

    StreamWorker worker() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void tenJobs() {
        redis.flushall();
        worker().createGroup();
        for (int i = 0; i < JOBS; i++) worker().submit("job-" + i);
    }

    @Test
    void everyJobIsDoneOnceEvenAfterAWorkerDisappears() {
        var held = worker().readNew("worker-a"); // worker A takes a batch... and stalls before XACK
        assertThat(held).hasSize(JOBS);

        try {
            await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(100)).until(() -> {
                worker().workOnce("worker-b"); // worker B keeps polling
                return redis.xpending(STREAM, GROUP).getCount() == 0;
            });
        } catch (ConditionTimeoutException e) {
            var stuck = redis.xpending(STREAM, GROUP, Range.create("-", "+"), Limit.from(1)).getFirst();
            assertThat(redis.xpending(STREAM, GROUP).getCount())
                    .as("entries still pending (XPENDING) after 5 s; e.g. %s owned by %s, idle %d ms, delivered %d time(s); jobs done: %d of %d",
                            stuck.getId(), stuck.getConsumer(), stuck.getMsSinceLastDelivery(),
                            stuck.getRedeliveryCount(), redis.scard(DONE), JOBS)
                    .isZero();
        }

        held.forEach(worker()::process); // A was only slow: it wakes up and finishes its batch too

        assertThat(redis.scard(DONE)).as("distinct jobs done").isEqualTo(JOBS);
        assertThat(redis.hget(ATTEMPTS, "job-0")).as("job-0 ran twice (A and B); the result counts once").isEqualTo("2");
        assertThat(redis.xpending(STREAM, GROUP).getCount()).as("pending entries").isZero();
    }
}
