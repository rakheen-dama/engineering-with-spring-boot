package com.engineeringwithspringboot.topk.ingest;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param topic                the views topic
 * @param partitions           its partitions; counter-service writes partition p to shard p % shards
 * @param key                  episode 7: what a view is keyed (and so partitioned) by
 * @param maxSkew              how far in the future a player's clock may be before a view is refused
 * @param sendTimeout          one deadline for a request: handing its views to the producer and their
 *                             acknowledgements. Checked before each send, so the worst case is longer: a send
 *                             started just before it can block up to {@code max.block.ms}, and a transaction's
 *                             commit or abort up to {@code max.block.ms} more (send-timeout + 2 x max.block.ms;
 *                             2 + 1 + 1 = 4 s by default, under the gateway's 5 s read timeout). On a cold start
 *                             a new producer's {@code initTransactions()} counts against the deadline; if it fails,
 *                             the answer comes within about {@code max.block.ms} + 1 s (closing the producer)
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
