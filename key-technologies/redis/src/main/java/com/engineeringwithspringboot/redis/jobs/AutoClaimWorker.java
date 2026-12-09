package com.engineeringwithspringboot.redis.jobs;

import io.lettuce.core.Consumer;
import io.lettuce.core.XAutoClaimArgs;
import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.stereotype.Component;

/**
 * ✅ Before reading new entries, take over pending ones that have sat unacknowledged for longer than
 * {@code min-idle}: {@code XAUTOCLAIM jobs workers <me> <min-idle> 0-0}. Their owner is presumed dead;
 * Redis moves them to this consumer and counts one more delivery.
 */
@Component("autoclaim")
class AutoClaimWorker extends StreamWorker {

    private final JobProperties properties;

    AutoClaimWorker(RedisCommands<String, String> redis, JobProperties properties) {
        super(redis);
        this.properties = properties;
    }

    @Override
    public int workOnce(String consumer) {
        var claimed = redis.xautoclaim(STREAM, XAutoClaimArgs.Builder
                .xautoclaim(Consumer.from(GROUP, consumer), properties.minIdle(), "0-0")
                .count(BATCH)).getMessages();
        claimed.forEach(this::process);
        var fresh = readNew(consumer);
        fresh.forEach(this::process);
        return claimed.size() + fresh.size();
    }
}
