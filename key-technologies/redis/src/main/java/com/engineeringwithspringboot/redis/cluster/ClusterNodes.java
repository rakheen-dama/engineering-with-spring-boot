package com.engineeringwithspringboot.redis.cluster;

import com.engineeringwithspringboot.redis.RedisInfo;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

/** Asks every primary in the cluster directly, one connection per node: what INFO each one reports. */
@Component
public class ClusterNodes {

    private final StatefulRedisClusterConnection<String, String> connection;

    ClusterNodes(StatefulRedisClusterConnection<String, String> connection) {
        this.connection = connection;
    }

    /** How many times each node ran {@code command} since its stats were last reset, by node address. */
    public Map<String, Long> calls(String command) {
        var calls = new TreeMap<String, Long>();
        for (var node : connection.getPartitions()) {
            var info = RedisInfo.read(connection.getConnection(node.getNodeId()).sync(), "commandstats");
            calls.put(node.getUri().getHost() + ":" + node.getUri().getPort(), info.calls(command));
        }
        return calls;
    }

    public void resetStats() {
        for (var node : connection.getPartitions()) connection.getConnection(node.getNodeId()).sync().configResetstat();
    }

    public void flushAll() {
        for (var node : connection.getPartitions()) connection.getConnection(node.getNodeId()).sync().flushall();
    }
}
