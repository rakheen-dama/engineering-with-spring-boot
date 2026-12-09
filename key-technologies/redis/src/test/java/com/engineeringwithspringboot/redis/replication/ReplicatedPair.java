package com.engineeringwithspringboot.redis.replication;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.redis.RedisInfo;
import com.engineeringwithspringboot.redis.TestcontainersConfiguration;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;

/**
 * A primary and its asynchronous replica ({@code --replicaof primary 6379}), of this test's own: the test
 * fails them over. There is no Sentinel; {@link #promoteReplica()} does by hand what Sentinel would.
 */
final class ReplicatedPair implements AutoCloseable {

    private final Network network = Network.newNetwork();
    private final GenericContainer<?> primary = new GenericContainer<>(TestcontainersConfiguration.REDIS)
            .withNetwork(network).withNetworkAliases("primary").withExposedPorts(6379);
    private final GenericContainer<?> replica = new GenericContainer<>(TestcontainersConfiguration.REDIS)
            .withNetwork(network).withExposedPorts(6379)
            .withCommand("redis-server", "--replicaof", "primary", "6379");

    private RedisClient primaryClient;
    private RedisClient replicaClient;
    private StatefulRedisConnection<String, String> primaryConnection;
    private StatefulRedisConnection<String, String> replicaConnection;

    ReplicatedPair start() {
        primary.start();
        replica.start();
        primaryClient = RedisClient.create("redis://%s:%d".formatted(primary.getHost(), primary.getMappedPort(6379)));
        replicaClient = RedisClient.create("redis://%s:%d".formatted(replica.getHost(), replica.getMappedPort(6379)));
        primaryConnection = primaryClient.connect();
        replicaConnection = replicaClient.connect();
        await().atMost(Duration.ofSeconds(30))
                .until(() -> RedisInfo.read(replica(), "replication").get("master_link_status").equals("up"));
        return this;
    }

    RedisCommands<String, String> primary() {
        return primaryConnection.sync();
    }

    RedisCommands<String, String> replica() {
        return replicaConnection.sync();
    }

    /**
     * The failover: the replica stops following and starts taking writes ({@code REPLICAOF NO ONE}). The old
     * primary is still up and still answers the clients that can reach it, as on the far side of a partition.
     */
    void promoteReplica() {
        replica().replicaofNoOne();
    }

    @Override
    public void close() {
        if (primaryConnection != null) primaryConnection.close();
        if (replicaConnection != null) replicaConnection.close();
        if (primaryClient != null) primaryClient.shutdown();
        if (replicaClient != null) replicaClient.shutdown();
        replica.stop();
        primary.stop();
        network.close();
    }
}
