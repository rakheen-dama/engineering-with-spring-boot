package com.engineeringwithspringboot.newsfeed.posts.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.json.JsonMapper;

/** post-service starts while a cache node hangs, so it has no connection to it yet, and many readers come at once. */
@Timeout(30)
class CacheNodeDownTest {

    @Test
    void oneReaderFindsOutForAllOfThem() throws Exception {
        var connections = new ConcurrentLinkedQueue<Socket>();
        try (var silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                while (true) {
                    try {
                        connections.add(silent.accept());       // and never a word
                    } catch (IOException e) {
                        return;
                    }
                }
            });
            try (var node = new CacheNode(URI.create("redis://127.0.0.1:" + silent.getLocalPort()), "", Duration.ofMillis(200),
                    Duration.ofSeconds(20), Duration.ofMinutes(1), JsonMapper.shared());
                 var readers = Executors.newFixedThreadPool(16)) {
                Callable<List<?>> read = () -> node.get(List.of("a post"));
                for (var answer : readers.invokeAll(IntStream.range(0, 16).mapToObj(i -> read).toList())) {
                    assertThat(answer.get()).as("a miss, not an error").isEmpty();
                }
            }
            assertThat(connections).as("readers who waited for a connection").hasSize(1);
        }
    }
}
