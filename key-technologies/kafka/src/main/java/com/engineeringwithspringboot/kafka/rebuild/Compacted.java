package com.engineeringwithspringboot.kafka.rebuild;

import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Log compaction: the broker's cleaner rewrites closed segments, keeping only the latest record of each
 * key. Old statuses disappear, the current status of every parcel stays forever (until a tombstone, a
 * null value, deletes the key). The topic becomes a durable table that any new consumer can rebuild from.
 */
@Component("compacted")
class Compacted implements StatusLog {

    private final StatusLogProperties properties;

    Compacted(StatusLogProperties properties) {
        this.properties = properties;
    }

    @Override
    public Map<String, String> topicConfig() {
        return Map.of(
                "cleanup.policy", "compact",
                "segment.ms", String.valueOf(properties.segment().toMillis()),
                // Clean as soon as any part of the log is dirty (default: half of it), and right away.
                "min.cleanable.dirty.ratio", "0.01",
                "min.compaction.lag.ms", "0");
    }
}
