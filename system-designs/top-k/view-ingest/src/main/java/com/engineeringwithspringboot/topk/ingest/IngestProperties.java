package com.engineeringwithspringboot.topk.ingest;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param topic                the views topic
 * @param partitions           its partitions; counter-service writes partition p to shard p % shards
 * @param key                  episode 7: what a view is keyed (and so partitioned) by
 * @param maxSkew              how far in the future a player's clock may be before a view is refused
 * @param sendTimeout          one deadline for a request: handing its views to the producer and their acknowledgements
 * @param requests             episode 11: how a request's views go to Kafka
 * @param transactionIdPrefix  episode 11: this instance's producers' transactional ids start with it (unique per
 *                             instance)
 */
@ConfigurationProperties("ingest")
public record IngestProperties(String topic, int partitions, PartitionKey key, Duration maxSkew,
                               Duration sendTimeout, Requests requests, String transactionIdPrefix) {

    /** Episode 11. */
    public enum Requests { INDEPENDENT, TRANSACTIONAL }
}
