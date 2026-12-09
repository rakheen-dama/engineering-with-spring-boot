package com.engineeringwithspringboot.redis.jobs;

import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.stereotype.Component;

/**
 * ❌ Only ever reads new entries. A worker that dies after XREADGROUP and before XACK leaves its entry in
 * the PEL, owned by a consumer that will never come back. Nobody reads it again: the job is never done.
 */
@Component("no-claim")
class NoClaimWorker extends StreamWorker {

    NoClaimWorker(RedisCommands<String, String> redis) {
        super(redis);
    }

    @Override
    public int workOnce(String consumer) {
        var entries = readNew(consumer);
        entries.forEach(this::process);
        return entries.size();
    }
}
