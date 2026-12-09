package com.engineeringwithspringboot.redis.cluster;

import io.lettuce.core.LMoveArgs;
import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;

/**
 * Episode 10a: a reliable queue in a Redis Cluster (long-running-tasks' pending/in-flight handoff).
 * {@code LMOVE pending inflight} takes a job and records it as in flight in one atomic command. A command
 * may only touch keys in one hash slot; the key names decide where they live.
 */
public abstract class JobQueue {

    protected final RedisAdvancedClusterCommands<String, String> cluster;

    protected JobQueue(RedisAdvancedClusterCommands<String, String> cluster) {
        this.cluster = cluster;
    }

    public abstract String pendingKey();

    public abstract String inflightKey();

    public void push(String job) {
        cluster.lpush(pendingKey(), job);
    }

    /** Oldest pending job, now in flight; null if none. */
    public String claim() {
        return cluster.lmove(pendingKey(), inflightKey(), LMoveArgs.Builder.rightLeft());
    }
}
