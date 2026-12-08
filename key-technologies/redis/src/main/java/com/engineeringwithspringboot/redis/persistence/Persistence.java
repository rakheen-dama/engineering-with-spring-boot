package com.engineeringwithspringboot.redis.persistence;

import java.util.List;

/**
 * Episode 4: what an acknowledged write survives. Persistence is server configuration, so each
 * strategy is the {@code redis-server} arguments it needs. They are startup arguments, not
 * {@code CONFIG SET}: a server restarted after a crash reads its config again, not what was set at runtime.
 */
public interface Persistence {

    List<String> serverArgs();
}
