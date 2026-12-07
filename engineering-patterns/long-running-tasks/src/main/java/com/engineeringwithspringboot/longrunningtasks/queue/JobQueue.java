package com.engineeringwithspringboot.longrunningtasks.queue;

import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * The dispatch queue, in Redis. Per strategy and queue name, two keys:
 * <ul>
 *   <li>{@code pending}: a list of job ids waiting for a worker;</li>
 *   <li>{@code inflight}: a sorted set of the ids workers hold, scored by the time their lease
 *       runs out. That score is a visibility timeout, like SQS's: a job whose lease has run out
 *       is given to someone else.</li>
 * </ul>
 * Only ids travel through Redis. The job itself lives in Postgres.
 *
 * <p>The scripts that write start with {@code #!lua}. Redis then refuses such a script as a
 * whole when it is out of memory, instead of letting it pop a job and fail halfway (episode 6).
 * Times come from the Redis server's clock, so every worker agrees on when a lease runs out.
 */
@Component
public class JobQueue {

    /** Move the oldest pending id to {@code inflight}. Skip an id that a worker already holds (a duplicate). */
    private static final RedisScript<String> TAKE = RedisScript.of("""
            #!lua
            local id = redis.call('RPOP', KEYS[1])
            if not id then return false end
            if redis.call('ZSCORE', KEYS[2], id) then return '' end
            local t = redis.call('TIME')
            local lease = tonumber(ARGV[1])
            local deadline = '+inf'
            if lease > 0 then deadline = t[1] * 1000 + math.floor(t[2] / 1000) + lease end
            redis.call('ZADD', KEYS[2], deadline, id)
            return id
            """, String.class);

    /** Push a held job's lease forward. 0 if it is no longer held (the reaper already gave it away). */
    private static final RedisScript<Long> BEAT = RedisScript.of("""
            #!lua
            if not redis.call('ZSCORE', KEYS[1], ARGV[1]) then return 0 end
            local t = redis.call('TIME')
            redis.call('ZADD', KEYS[1], t[1] * 1000 + math.floor(t[2] / 1000) + tonumber(ARGV[2]), ARGV[1])
            return 1
            """, Long.class);

    /** How many held jobs have run out of lease. Read-only, so it runs even when Redis is full. */
    private static final RedisScript<Long> EXPIRED = RedisScript.of("""
            #!lua flags=no-writes
            local t = redis.call('TIME')
            return redis.call('ZCOUNT', KEYS[1], '-inf', t[1] * 1000 + math.floor(t[2] / 1000))
            """, Long.class);

    /** Put every job whose lease ran out back on {@code pending}. One script, so a job is never in neither. */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> REAP = RedisScript.of("""
            #!lua
            local t = redis.call('TIME')
            local ids = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', t[1] * 1000 + math.floor(t[2] / 1000), 'LIMIT', 0, 100)
            for _, id in ipairs(ids) do
              redis.call('ZREM', KEYS[1], id)
              redis.call('LPUSH', KEYS[2], id)
            end
            return ids
            """, List.class);

    /** Give a held job back right away (after an error, or to another queue in episode 7). */
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            #!lua
            redis.call('ZREM', KEYS[1], ARGV[1])
            return redis.call('LPUSH', KEYS[2], ARGV[1])
            """, Long.class);

    private final StringRedisTemplate redis;

    public JobQueue(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void push(String strategy, String queue, long jobId) {
        redis.opsForList().leftPush(pendingKey(strategy, queue), Long.toString(jobId));
    }

    public long depth(String strategy, String queue) {
        Long size = redis.opsForList().size(pendingKey(strategy, queue));
        return size == null ? 0 : size;
    }

    public long inflight(String strategy, String queue) {
        Long size = redis.opsForZSet().zCard(inflightKey(strategy, queue));
        return size == null ? 0 : size;
    }

    /** What a worker got from {@link #take}: nothing waiting, a duplicate it skipped, or a job. */
    public sealed interface Taken {
        record Empty() implements Taken {}

        record Duplicate() implements Taken {}

        record Id(long jobId) implements Taken {}
    }

    /** @param lease how long the worker may hold the job without checking in; {@link Duration#ZERO} = forever. */
    public Taken take(String strategy, String queue, Duration lease) {
        if (depth(strategy, queue) == 0) {
            return new Taken.Empty(); // checked first, so idle workers never run a write script
        }
        String id = redis.execute(TAKE, List.of(pendingKey(strategy, queue), inflightKey(strategy, queue)),
                Long.toString(lease.toMillis()));
        if (id == null) {
            return new Taken.Empty();
        }
        return id.isEmpty() ? new Taken.Duplicate() : new Taken.Id(Long.parseLong(id));
    }

    /** @return false if the job is no longer ours: its lease ran out and the reaper gave it away. */
    public boolean beat(String strategy, String queue, long jobId, Duration lease) {
        Long held = redis.execute(BEAT, List.of(inflightKey(strategy, queue)), Long.toString(jobId),
                Long.toString(lease.toMillis()));
        return held != null && held == 1;
    }

    /** The job is finished (or was not ours to run). */
    public void ack(String strategy, String queue, long jobId) {
        redis.opsForZSet().remove(inflightKey(strategy, queue), Long.toString(jobId));
    }

    public void release(String strategy, String fromQueue, String toQueue, long jobId) {
        redis.execute(RELEASE, List.of(inflightKey(strategy, fromQueue), pendingKey(strategy, toQueue)), Long.toString(jobId));
    }

    /** @return the ids put back on {@code pending}. */
    public List<Long> reap(String strategy, String queue) {
        Long expired = redis.execute(EXPIRED, List.of(inflightKey(strategy, queue)));
        if (expired == null || expired == 0) {
            return List.of();
        }
        List<?> ids = redis.execute(REAP, List.of(inflightKey(strategy, queue), pendingKey(strategy, queue)));
        return ids == null ? List.of() : ids.stream().map(id -> Long.parseLong(id.toString())).toList();
    }


    static String pendingKey(String strategy, String queue) {
        return "lrt:" + strategy + ":" + queue + ":pending";
    }

    static String inflightKey(String strategy, String queue) {
        return "lrt:" + strategy + ":" + queue + ":inflight";
    }
}
