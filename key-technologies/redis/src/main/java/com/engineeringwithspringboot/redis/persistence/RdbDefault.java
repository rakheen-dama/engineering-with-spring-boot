package com.engineeringwithspringboot.redis.persistence;

import java.util.List;
import org.springframework.stereotype.Component;

/**
 * ❌ The image's defaults: no AOF; an RDB snapshot after 3600 s with 1 change, 300 s with 100, or 60 s with
 * 10,000. Redis replies OK to a write long before any snapshot holds it. A {@code kill -9} loses
 * everything since the last snapshot.
 */
@Component("rdb-default")
class RdbDefault implements Persistence {

    @Override
    public List<String> serverArgs() {
        return List.of();
    }
}
