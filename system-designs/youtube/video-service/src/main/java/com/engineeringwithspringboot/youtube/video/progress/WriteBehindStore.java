package com.engineeringwithspringboot.youtube.video.progress;

import com.engineeringwithspringboot.youtube.video.VideoProperties;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Reports update a Redis hash per viewer and video, and mark it dirty; every {@code flush-every}, the flusher takes
 * the dirty set and writes each one's latest position to Postgres: one row write per viewer and video per flush,
 * however many reports came in between. What a Redis loss costs is the positions reported since the last flush.
 * <ul>
 *   <li>A position Postgres doesn't have yet has no TTL; the flusher gives it one ({@code key-ttl}) once Postgres has
 *       exactly it. With Redis's {@code volatile-lru} (compose.yaml), memory pressure evicts only what Postgres
 *       already holds.</li>
 *   <li>The flusher moves the marks it takes into an in-flight set in the same step, and clears each once written:
 *       a flusher that dies, or a write that fails, leaves the mark to be flushed again, never lost.</li>
 *   <li>With {@code session-sequence} ordering, a Lua script applies a report only if it comes after the stored one,
 *       in one step. If Redis doesn't have the position, the script says so, and the report is applied after
 *       loading it from Postgres: a late report can't overwrite a newer position that was already flushed.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "video.progress.store", havingValue = "write-behind", matchIfMissing = true)
public class WriteBehindStore implements ProgressStore {

    private static final Logger log = LoggerFactory.getLogger(WriteBehindStore.class);

    /**
     * KEYS: the position hash, the dirty set. ARGV: session, seq, position, mode, dirty member. Mode 0: apply (last
     * arrival). Mode 1: apply only after the stored position; -1 if Redis has none. Mode 2: the same, but none
     * stored counts as earliest (Postgres has none either). Returns 1 if applied, 0 if it comes before the stored one.
     */
    private static final RedisScript<Long> REPORT = RedisScript.of("""
            #!lua
            if ARGV[4] ~= '0' then
              local stored = redis.call('HMGET', KEYS[1], 'session', 'seq')
              if stored[1] then
                local session, seq = tonumber(stored[1]), tonumber(stored[2])
                local s, q = tonumber(ARGV[1]), tonumber(ARGV[2])
                if s < session or (s == session and q <= seq) then
                  return 0
                end
              elseif ARGV[4] == '1' then
                return -1
              end
            end
            redis.call('HSET', KEYS[1], 'session', ARGV[1], 'seq', ARGV[2], 'position', ARGV[3])
            redis.call('PERSIST', KEYS[1])
            redis.call('SADD', KEYS[2], ARGV[5])
            return 1
            """, Long.class);

    /**
     * KEYS: the position hash. ARGV: session, seq, position, TTL seconds. Fills it from Postgres only if Redis
     * doesn't have it; with a TTL, since Postgres has it.
     */
    private static final RedisScript<Long> LOAD = RedisScript.of("""
            #!lua
            if redis.call('EXISTS', KEYS[1]) == 1 then
              return 0
            end
            redis.call('HSET', KEYS[1], 'session', ARGV[1], 'seq', ARGV[2], 'position', ARGV[3])
            redis.call('EXPIRE', KEYS[1], ARGV[4])
            return 1
            """, Long.class);

    /** KEYS: the dirty set, the in-flight set. ARGV: how many. Moves up to that many marks into the in-flight set. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static final RedisScript<List<String>> TAKE = (RedisScript) RedisScript.of("""
            #!lua
            local members = redis.call('SPOP', KEYS[1], ARGV[1])
            if #members > 0 then
              redis.call('SADD', KEYS[2], unpack(members))
            end
            return members
            """, List.class);

    /** KEYS: the dirty set, the in-flight set. Marks a flusher took and never cleared go back to the dirty set. */
    private static final RedisScript<Long> RECOVER = RedisScript.of("""
            #!lua
            if redis.call('EXISTS', KEYS[2]) == 0 then
              return 0
            end
            local n = redis.call('SCARD', KEYS[2])
            redis.call('SUNIONSTORE', KEYS[1], KEYS[1], KEYS[2])
            redis.call('DEL', KEYS[2])
            return n
            """, Long.class);

    /**
     * KEYS: the position hash. ARGV: the session and seq that were written, TTL seconds. Gives the hash its TTL only
     * if it still holds what was written (a report since made it dirty again).
     */
    private static final RedisScript<Long> FLUSHED = RedisScript.of("""
            #!lua
            local stored = redis.call('HMGET', KEYS[1], 'session', 'seq')
            if stored[1] == ARGV[1] and stored[2] == ARGV[2] then
              return redis.call('EXPIRE', KEYS[1], ARGV[3])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ProgressTable table;
    private final VideoProperties.Progress settings;
    private final String prefix;
    private final AtomicLong flushes = new AtomicLong();

    WriteBehindStore(StringRedisTemplate redis, ProgressTable table, VideoProperties properties,
                     @Value("${video.cache.prefix:}") String prefix) {
        this.redis = redis;
        this.table = table;
        this.settings = properties.progress();
        this.prefix = prefix;
    }

    @Override
    public boolean report(String viewer, UUID video, Position report) {
        var key = key(viewer, video);
        if (!settings.ordered()) {
            return apply(key, viewer, video, report, "0") == 1;
        }
        long applied = apply(key, viewer, video, report, "1");
        if (applied == -1) {                               // not in Redis: load what Postgres has, then try again
            var stored = table.read(viewer, video);
            stored.ifPresent(position -> load(key, position));
            applied = apply(key, viewer, video, report, stored.isPresent() ? "1" : "2");
        }
        return applied == 1;
    }

    private long apply(String key, String viewer, UUID video, Position report, String mode) {
        Long result = redis.execute(REPORT, List.of(key, dirtyKey()), String.valueOf(report.session()),
                String.valueOf(report.seq()), String.valueOf(report.positionSeconds()), mode, member(viewer, video));
        return result == null ? 0 : result;
    }

    @Override
    public Optional<Position> read(String viewer, UUID video) {
        var key = key(viewer, video);
        var fields = redis.<String, String>opsForHash().entries(key);
        if (!fields.isEmpty()) {
            return Optional.of(position(fields));
        }
        var stored = table.read(viewer, video);
        stored.ifPresent(position -> load(key, position));
        return stored;
    }

    /**
     * Writes the dirty positions to Postgres, each at most once per flush, and at most as many as were dirty when the
     * flush started: a viewer who reports again meanwhile waits for the next one. Marks move to an in-flight set as
     * they are taken, so instances flushing at the same time share the work and a flusher that dies loses nothing.
     */
    @Scheduled(fixedDelayString = "${video.progress.flush-every}")
    void flush() {
        redis.execute(RECOVER, List.of(dirtyKey(), inflightKey()));
        Long dirty = redis.opsForSet().size(dirtyKey());
        long budget = dirty == null ? 0 : dirty;
        if (budget == 0) {
            return;
        }
        flushes.incrementAndGet();
        var written = new java.util.HashSet<String>();
        while (budget > 0) {
            List<String> batch = take((int) Math.min(budget, 500));
            if (batch.isEmpty()) {
                break;
            }
            budget -= batch.size();
            for (var member : batch) {
                if (!written.add(member)) {
                    redis.opsForSet().move(inflightKey(), member, dirtyKey());   // reported again: next flush
                    continue;
                }
                flushOne(member);
            }
        }
    }

    private void flushOne(String member) {
        try {
            var video = UUID.fromString(member.substring(0, 36));
            var viewer = member.substring(37);
            var key = key(viewer, video);
            var fields = redis.<String, String>opsForHash().entries(key);
            if (!fields.isEmpty()) {                       // empty: expired, so Postgres has it already
                var position = position(fields);
                table.write(viewer, video, position);
                redis.execute(FLUSHED, List.of(key), fields.get("session"), fields.get("seq"),
                        String.valueOf(settings.keyTtl().toSeconds()));
            }
            redis.opsForSet().remove(inflightKey(), member);
        } catch (IllegalArgumentException | StringIndexOutOfBoundsException e) {
            redis.opsForSet().remove(inflightKey(), member);
            log.warn("Dropped malformed progress mark {}", member, e);
        } catch (RuntimeException e) {
            redis.opsForSet().move(inflightKey(), member, dirtyKey());
            log.warn("Progress of {} not flushed; retried next flush", member, e);
        }
    }

    /** Flushes that found anything to write. */
    public long flushes() {
        return flushes.get();
    }

    private List<String> take(int count) {
        List<String> members = redis.execute(TAKE, List.of(dirtyKey(), inflightKey()), String.valueOf(count));
        return members == null ? List.of() : members;
    }

    private void load(String key, Position position) {
        redis.execute(LOAD, List.of(key), String.valueOf(position.session()), String.valueOf(position.seq()),
                String.valueOf(position.positionSeconds()), String.valueOf(settings.keyTtl().toSeconds()));
    }

    private static Position position(java.util.Map<String, String> fields) {
        return new Position(Long.parseLong(fields.get("session")), Long.parseLong(fields.get("seq")),
                Double.parseDouble(fields.get("position")));
    }

    private String key(String viewer, UUID video) {
        return prefix + "progress:" + video + ":" + viewer;
    }

    private String dirtyKey() {
        return prefix + "progress:dirty";
    }

    private String inflightKey() {
        return prefix + "progress:inflight";
    }

    private static String member(String viewer, UUID video) {
        return video + ":" + viewer;
    }
}
