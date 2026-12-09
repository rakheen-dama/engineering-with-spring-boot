package com.engineeringwithspringboot.redis.feed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A listener may close itself from its own callback ("I got what I wanted, stop"). */
@RedisIntegrationTest
class StreamListenerCloseTest {

    @Autowired Map<String, Feed> strategies;
    @Autowired RedisCommands<String, String> redis;

    @Test
    void aListenerCanCloseItselfFromItsCallback() {
        redis.flushall();
        var feed = strategies.get("stream");
        var self = new AtomicReference<Feed.Listener>();
        var closed = new CompletableFuture<Void>();

        self.set(feed.listen("orders", null, message -> {
            self.get().close(); // runs on the listener's own reader thread
            closed.complete(null);
        }));
        feed.publish("orders", "1");

        await().atMost(Duration.ofSeconds(5)).until(closed::isDone);
        assertThat(closed).isCompleted();
    }
}
