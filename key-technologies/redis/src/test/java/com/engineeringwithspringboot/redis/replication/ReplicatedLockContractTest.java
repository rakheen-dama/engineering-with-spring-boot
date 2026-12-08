package com.engineeringwithspringboot.redis.replication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.redis.RedisInfo;
import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
public abstract class ReplicatedLockContractTest {

    static final String CONCERT = "concert:343";
    static final Duration TTL = Duration.ofSeconds(30);

    @Autowired Map<String, ReplicatedLock> strategies;
    ReplicatedPair pair;

    protected abstract String strategy();

    ReplicatedLock lock() {
        return strategies.get(strategy());
    }

    @BeforeEach
    void startPair() {
        pair = new ReplicatedPair(); // assigned first: stopPair() can clean up even if start() fails
        pair.start();
    }

    @AfterEach
    void stopPair() {
        if (pair != null) pair.close();
    }

    @Test
    void locksWhileTheReplicaKeepsUp() {
        assertThat(lock().tryAcquire(pair.primary(), CONCERT, "A", TTL)).as("A acquires on a healthy primary").isTrue();
        await().atMost(Duration.ofSeconds(5)).until(() -> "A".equals(pair.replica().get(ReplicatedLock.key(CONCERT))));
    }

    @Test
    void atMostOneHolderAcrossAFailover() {
        pair.promoteReplica();

        boolean a = lock().tryAcquire(pair.primary(), CONCERT, "A", TTL); // A still reaches the old primary
        var oldPrimary = RedisInfo.read(pair.primary(), "replication");
        boolean b = lock().tryAcquire(pair.replica(), CONCERT, "B", TTL); // B reaches the promoted replica

        assertThat(a && b)
                .as("two holders of %s: A on the old primary (acquired=%s; its connected_slaves=%s), "
                                + "B on the promoted replica (acquired=%s; it has %s=%s)",
                        ReplicatedLock.key(CONCERT), a, oldPrimary.get("connected_slaves"), b,
                        ReplicatedLock.key(CONCERT), pair.replica().get(ReplicatedLock.key(CONCERT)))
                .isFalse();
    }
}
