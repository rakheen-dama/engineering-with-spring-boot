package com.engineeringwithspringboot.topk.ingest;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param topic       the views topic
 * @param partitions  its partitions; counter-service writes partition p to shard p % shards
 * @param key         episode 7: what a view is keyed (and so partitioned) by
 * @param maxSkew     how far in the future a player's clock may be before a view is refused
 * @param sendTimeout how long a request waits for Kafka to take its views
 */
@ConfigurationProperties("ingest")
public record IngestProperties(String topic, int partitions, PartitionKey key, Duration maxSkew,
                               Duration sendTimeout) {
}
