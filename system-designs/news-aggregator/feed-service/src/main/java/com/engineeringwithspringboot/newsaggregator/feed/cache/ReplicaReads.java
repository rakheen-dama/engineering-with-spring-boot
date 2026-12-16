package com.engineeringwithspringboot.newsaggregator.feed.cache;

import io.lettuce.core.ReadFrom;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.masterreplica.MasterReplica;
import java.util.List;

/**
 * ✅ Episode 8. Lettuce's primary/replica connection over a static list of nodes (it asks each one its ROLE):
 * writes go to the primary, reads to any replica. Reads spread over the replicas, and go on while the primary is
 * down. The price is staleness: replication is asynchronous, so a replica may not have the newest article yet.
 */
class ReplicaReads implements RedisReads {

    @Override
    public StatefulRedisConnection<String, String> connect(RedisClient client, List<RedisURI> nodes) {
        var connection = MasterReplica.connect(client, StringCodec.UTF8, nodes);
        connection.setReadFrom(ReadFrom.ANY_REPLICA);
        return connection;
    }
}
