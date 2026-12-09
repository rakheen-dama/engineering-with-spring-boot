package com.engineeringwithspringboot.redis.jobs;

import io.lettuce.core.Consumer;
import io.lettuce.core.RedisBusyException;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.XGroupCreateArgs;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.XReadArgs.StreamOffset;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.List;
import java.util.Map;

/**
 * Episode 8: a stream as a work queue. {@code XADD jobs} appends a job; workers in the consumer group
 * {@code workers} take entries with {@code XREADGROUP} and confirm each with {@code XACK}. Until then the
 * group lists the entry as pending (the PEL): who has it, how long ago, how many deliveries.
 *
 * <p>Doing a job is idempotent ({@code SADD jobs:done}), because a slow worker looks exactly like a dead
 * one: when its job is handed to someone else, it may still finish too. {@code jobs:attempts} counts runs.
 */
public abstract class StreamWorker {

    public static final String STREAM = "jobs";
    public static final String GROUP = "workers";
    public static final String DONE = "jobs:done";
    public static final String ATTEMPTS = "jobs:attempts";
    static final int BATCH = 10;

    protected final RedisCommands<String, String> redis;

    protected StreamWorker(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    public void createGroup() {
        try {
            redis.xgroupCreate(StreamOffset.from(STREAM, "0-0"), GROUP, XGroupCreateArgs.Builder.mkstream());
        } catch (RedisBusyException alreadyExists) {
            // BUSYGROUP: another instance made it first
        }
    }

    public String submit(String jobId) {
        return redis.xadd(STREAM, Map.of("job", jobId));
    }

    /** New entries ({@code >}) for this consumer. They are pending until acknowledged. */
    @SuppressWarnings("unchecked") // XREADGROUP takes StreamOffset varargs
    public List<StreamMessage<String, String>> readNew(String consumer) {
        return redis.xreadgroup(Consumer.from(GROUP, consumer), XReadArgs.Builder.count(BATCH), StreamOffset.lastConsumed(STREAM));
    }

    /** Do the job (idempotently), then acknowledge the entry. */
    public void process(StreamMessage<String, String> entry) {
        var job = entry.getBody().get("job");
        redis.hincrby(ATTEMPTS, job, 1);
        redis.sadd(DONE, job);
        redis.xack(STREAM, GROUP, entry.getId());
    }

    /** One pass of the worker loop; returns how many entries it processed. */
    public abstract int workOnce(String consumer);
}
