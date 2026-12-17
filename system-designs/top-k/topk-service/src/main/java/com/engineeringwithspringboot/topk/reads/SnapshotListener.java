package com.engineeringwithspringboot.topk.reads;

import io.lettuce.core.SetArgs;
import io.lettuce.core.api.sync.RedisCommands;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Copies counter-service's snapshots into Redis, one key per window. Its own consumer group per instance, from the
 * start of the compacted topic: every instance sees every window's newest snapshot.
 *
 * <p>Episode 3: with {@code on-stale: expire} ❌ a snapshot is set with a TTL, so while counter-service is down the
 * keys run out and readers get 503s for an answer that was a few minutes old. With {@code serve} it stays until a
 * newer one replaces it, and readers see its {@code asOf}.
 */
@Component
class SnapshotListener {

    private final RedisCommands<String, String> redis;
    private final TopKProperties properties;

    SnapshotListener(RedisCommands<String, String> redis, TopKProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    @KafkaListener(topics = "${topk.topics.snapshots}",
            groupId = "#{'${topk.group}-' + T(java.util.UUID).randomUUID()}")
    void onSnapshot(ConsumerRecord<String, String> record) {
        var key = PrecomputedReads.snapshotKey(properties.redis().prefix(), record.key());
        if (properties.onStale() == TopKProperties.OnStale.EXPIRE) {
            redis.set(key, record.value(), SetArgs.Builder.ex(properties.snapshotTtl()));
        } else {
            redis.set(key, record.value());
        }
    }
}
