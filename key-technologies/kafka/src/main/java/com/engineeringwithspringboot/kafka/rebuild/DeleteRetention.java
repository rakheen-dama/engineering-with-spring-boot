package com.engineeringwithspringboot.kafka.rebuild;

import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * ❌ The default cleanup policy: whole segments are deleted once their newest record is older than
 * {@code retention.ms} (7 days by default). Right for events, wrong for state: a parcel that has not changed
 * for longer than the retention vanishes from the topic, and a view rebuilt from it forgets the parcel.
 */
@Component("delete-retention")
class DeleteRetention implements StatusLog {

    private final StatusLogProperties properties;

    DeleteRetention(StatusLogProperties properties) {
        this.properties = properties;
    }

    @Override
    public Map<String, String> topicConfig() {
        return Map.of(
                "cleanup.policy", "delete",
                "retention.ms", String.valueOf(properties.retention().toMillis()),
                "segment.ms", String.valueOf(properties.segment().toMillis()));
    }
}
