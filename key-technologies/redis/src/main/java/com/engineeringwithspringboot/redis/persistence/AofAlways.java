package com.engineeringwithspringboot.redis.persistence;

import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ✅ Append every write to the AOF and fsync it before replying. The cost is a disk sync per write (Redis
 * groups the writes of one event-loop pass into one sync).
 *
 * <p>What the episode's {@code kill -9} proves is the AOF itself: Redis writes each command to the file before
 * it replies, and killing the process does not throw away what the OS already holds. So
 * {@code appendfsync everysec} would pass the same test. The fsync policy matters when the machine dies
 * (power, kernel), which a container kill cannot show: then {@code everysec} can lose about the last second.
 */
@Component("aof-always")
class AofAlways implements Persistence {

    @Override
    public List<String> serverArgs() {
        return List.of("--appendonly", "yes", "--appendfsync", "always");
    }
}
