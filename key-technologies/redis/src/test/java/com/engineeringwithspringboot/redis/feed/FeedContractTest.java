package com.engineeringwithspringboot.redis.feed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
public abstract class FeedContractTest {

    @Autowired Map<String, Feed> strategies;
    @Autowired RedisCommands<String, String> redis;

    protected abstract String strategy();

    Feed feed() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void clean() {
        redis.flushall();
    }

    @Test
    void aSubscriberThatDropsOffMissesNothing() {
        var received = new CopyOnWriteArrayList<Feed.Message>();

        String lastSeen;
        try (var listener = feed().listen("orders", null, received::add)) {
            feed().publish("orders", "1");
            await().atMost(Duration.ofSeconds(5)).until(() -> received.size() == 1);
            lastSeen = listener.lastSeen();
        } // the subscriber drops off

        await().atMost(Duration.ofSeconds(5)).until(() -> redis.pubsubNumsub("orders").get("orders") == 0);
        feed().publish("orders", "2");
        feed().publish("orders", "3");

        try (var _ = feed().listen("orders", lastSeen, received::add)) { // it comes back
            feed().publish("orders", "4");
            await().atMost(Duration.ofSeconds(5)).until(() -> texts(received).contains("4"));
        }

        assertThat(texts(received))
                .as("messages the subscriber saw; 2 and 3 were published while it was away (PUBSUB NUMSUB orders = 0)")
                .containsExactly("1", "2", "3", "4");
    }

    static List<String> texts(List<Feed.Message> messages) {
        return messages.stream().map(Feed.Message::text).toList();
    }
}
