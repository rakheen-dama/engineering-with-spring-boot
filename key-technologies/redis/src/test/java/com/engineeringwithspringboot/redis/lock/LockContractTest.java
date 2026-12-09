package com.engineeringwithspringboot.redis.lock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.redis.Race;
import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
public abstract class LockContractTest {

    static final String CONCERT = "concert:343";

    @Autowired Map<String, Lock> strategies;
    @Autowired RedisCommands<String, String> redis;

    protected abstract String strategy();

    Lock lock() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void clean() {
        redis.flushall();
    }

    @Test
    void oneHolderAtATime() throws Exception {
        var holders = new AtomicInteger();
        Race.run(20, client -> lock().tryAcquire(CONCERT, Duration.ofSeconds(30)).ifPresent(t -> holders.incrementAndGet()));
        assertThat(holders).hasValue(1);
    }

    @Test
    void aLateReleaseLeavesTheNextHoldersLockAlone() {
        // A takes a short lease, then stalls (a GC pause, a slow call) past its end.
        var a = lock().tryAcquire(CONCERT, Duration.ofMillis(200)).orElseThrow();
        await().atMost(Duration.ofSeconds(5)).until(() -> redis.exists(Lock.key(CONCERT)) == 0); // Redis expired it
        var b = lock().tryAcquire(CONCERT, Duration.ofSeconds(30)).orElseThrow();

        lock().release(CONCERT, a); // A wakes up and releases "its" lock

        assertThat(redis.get(Lock.key(CONCERT)))
                .as("%s after A's late release (A's token %s, B's token %s)", Lock.key(CONCERT), a, b)
                .isEqualTo(b);
    }
}
