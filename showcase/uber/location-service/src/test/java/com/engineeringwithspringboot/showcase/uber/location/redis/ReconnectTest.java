package com.engineeringwithspringboot.showcase.uber.location.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.uber.location.LocationProperties;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** contracts/redis.md: a lost connection is tried again at least every second, whatever the other servers do. */
class ReconnectTest {

    @Configuration
    @EnableScheduling
    static class Scheduling {
    }

    /** Takes connections, and either never says a word or hangs up at once. */
    private static final class Door implements AutoCloseable {

        private final ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final List<Long> tries = new CopyOnWriteArrayList<>();
        private final List<Socket> silent = new CopyOnWriteArrayList<>();

        private Door(boolean hangsUp) throws IOException {
            Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        var caller = socket.accept();
                        tries.add(System.nanoTime());
                        if (hangsUp) {
                            caller.close();
                        } else {
                            silent.add(caller);
                        }
                    }
                } catch (IOException e) {
                    // closed
                }
            });
        }

        @Override
        public void close() throws IOException {
            socket.close();
            for (var caller : silent) {
                caller.close();
            }
        }
    }

    @Test
    void aFrozenServerDoesNotHoldUpTheOthers() throws Exception {
        try (var gone = new Door(true); var frozen = new Door(false); var context = new AnnotationConfigApplicationContext()) {
            var redis = new LocationProperties.Redis(List.of("127.0.0.1:" + gone.socket.getLocalPort(), "127.0.0.1:" + frozen.socket.getLocalPort()),
                    false, "location", "test-password", Duration.ofSeconds(1), Duration.ofSeconds(1));
            TestPropertyValues.of("location.redis.reconnect-every=1s").applyTo(context);
            context.registerBean(LocationProperties.class, () -> new LocationProperties(null, redis));
            context.register(Scheduling.class, RedisServers.class);
            context.refresh();
            TimeUnit.MILLISECONDS.sleep(7_500);

            var pauses = IntStream.range(1, gone.tries.size())
                    .mapToObj(i -> (gone.tries.get(i) - gone.tries.get(i - 1)) / 1_000_000).toList();
            assertThat(pauses).as("ms between two tries").hasSizeGreaterThanOrEqualTo(5).allSatisfy(ms -> assertThat(ms).isLessThan(1_500));
            assertThat(frozen.tries).as("it is tried on, too, and never twice at once").hasSizeBetween(3, 8);
        }
    }
}
