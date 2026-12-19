package com.engineeringwithspringboot.showcase.youtube.video.positions;

import com.engineeringwithspringboot.showcase.youtube.video.redis.RedisGate;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Positions in Redis: a hash {@code position:<clip>:<person>} each, and {@code positions:unsaved}, a sorted set of those
 * that Postgres hasn't got yet, by the time since when. <b>A position in that set has no TTL</b>, so Redis never throws it
 * away when memory runs short; one that Postgres has too, has one. Every step that looks and then writes is one script.
 * Each of the methods throws {@link RedisGate.Away}.
 */
@Component
class LivePositions {

    enum Result { SAVED, LATE, SUPERSEDED, UNKNOWN }

    /** {@code seconds}: the position that counts now. */
    record Answer(Result result, long viewing, long order, double seconds) {
    }

    private static final String UNSAVED = "positions:unsaved";
    private static final Duration KEPT = Duration.ofDays(1);

    /**
     * {@code KEYS}: the position, the unsaved ones. {@code ARGV}: viewing, order, position and its name there; then what
     * Postgres has, for when Redis has nothing: viewing, order, position, all 0 if nothing either, or left out if it wasn't
     * asked. The numbers are below 2^53, so Lua compares them exactly.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static final RedisScript<List<String>> REPORT = (RedisScript) new DefaultRedisScript<>("""
            #!lua
            local held = redis.call('HMGET', KEYS[1], 'viewing', 'order', 'position')
            if not held[1] then
              if not ARGV[5] then return {'UNKNOWN', '0', '0', '0'} end
              held = {ARGV[5], ARGV[6], ARGV[7]}
            end
            local viewing, held_viewing = tonumber(ARGV[1]), tonumber(held[1])
            if viewing < held_viewing then return {'SUPERSEDED', held[1], held[2], held[3]} end
            if viewing == held_viewing and tonumber(ARGV[2]) <= tonumber(held[2]) then
              return {'LATE', held[1], held[2], held[3]}
            end
            local time = redis.call('TIME')
            local now = time[1] * 1000 + math.floor(time[2] / 1000)
            redis.call('HSET', KEYS[1], 'viewing', ARGV[1], 'order', ARGV[2], 'position', ARGV[3],
                       'at', string.format('%.0f', now))
            redis.call('PERSIST', KEYS[1])
            redis.call('ZADD', KEYS[2], 'NX', now, ARGV[4])
            return {'SAVED', ARGV[1], ARGV[2], ARGV[3]}
            """, List.class);

    /** Four values for each key; empty ones where there is nothing. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static final RedisScript<List<String>> READ = (RedisScript) new DefaultRedisScript<>("""
            #!lua flags=no-writes
            local all = {}
            for _, key in ipairs(KEYS) do
              local held = redis.call('HMGET', key, 'viewing', 'order', 'position', 'at')
              for i = 1, 4 do all[#all + 1] = held[i] or '' end
            end
            return all
            """, List.class);

    /**
     * {@code KEYS}: the unsaved ones, then positions. {@code ARGV}: the TTL, then for each position its name and the viewing
     * and order that Postgres has (empty: none). The same as here: saved. Newer there: dropped, to be loaded again. Nothing
     * there after it was sent: there is no such clip or person. Newer here, by a report of the meantime: the next flush's.
     * Allowed when memory is full, because this is what makes room.
     */
    private static final RedisScript<Long> SETTLE = new DefaultRedisScript<>("""
            #!lua flags=allow-oom
            local time = redis.call('TIME')
            local now = time[1] * 1000 + math.floor(time[2] / 1000)
            local saved = 0
            for i = 2, #KEYS do
              local name, viewing, order = ARGV[3 * i - 4], tonumber(ARGV[3 * i - 3]), tonumber(ARGV[3 * i - 2])
              local held = redis.call('HMGET', KEYS[i], 'viewing', 'order')
              local held_viewing, held_order = tonumber(held[1] or '0'), tonumber(held[2] or '0')
              if viewing and (held_viewing > viewing or held_viewing == viewing and held_order > order) then
                redis.call('ZADD', KEYS[1], 'XX', now, name)
              else
                redis.call('ZREM', KEYS[1], name)
                if viewing and held_viewing == viewing and held_order == order then
                  redis.call('EXPIRE', KEYS[i], ARGV[1])
                  saved = saved + 1
                else
                  redis.call('DEL', KEYS[i])
                end
              end
            end
            return saved
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RedisGate gate;

    LivePositions(StringRedisTemplate redis, RedisGate gate) {
        this.redis = redis;
        this.gate = gate;
    }

    /** {@link Result#UNKNOWN}: Redis hasn't got it. Ask Postgres, and report again with what it has. */
    Answer report(Place place, long viewing, long order, double seconds) {
        return report(List.of(key(place), UNSAVED), Long.toString(viewing), Long.toString(order), Double.toString(seconds),
                place.member());
    }

    Answer report(Place place, long viewing, long order, double seconds, Optional<Position> saved) {
        return report(List.of(key(place), UNSAVED), Long.toString(viewing), Long.toString(order), Double.toString(seconds),
                place.member(), Long.toString(saved.map(Position::viewing).orElse(0L)),
                Long.toString(saved.map(Position::order).orElse(0L)), Double.toString(saved.map(Position::seconds).orElse(0.0)));
    }

    private Answer report(List<String> keys, Object... arguments) {
        var answer = gate.ask(() -> redis.execute(REPORT, keys, arguments));
        return new Answer(Result.valueOf(answer.get(0)), Long.parseLong(answer.get(1)), Long.parseLong(answer.get(2)),
                Double.parseDouble(answer.get(3)));
    }

    Optional<Position> find(Place place) {
        return Optional.ofNullable(find(List.of(place)).get(place));
    }

    /** Those of these that Redis has. */
    Map<Place, Position> find(List<Place> places) {
        var found = new HashMap<Place, Position>();
        if (places.isEmpty()) {
            return found;
        }
        var values = gate.ask(() -> redis.execute(READ, places.stream().map(LivePositions::key).toList()));
        for (int i = 0; i < places.size(); i++) {
            var of = values.subList(4 * i, 4 * i + 4);
            if (!of.getFirst().isEmpty()) {
                found.put(places.get(i), new Position(Long.parseLong(of.get(0)), Long.parseLong(of.get(1)),
                        Double.parseDouble(of.get(2)), Instant.ofEpochMilli(Long.parseLong(of.get(3)))));
            }
        }
        return found;
    }

    /** Places unsaved since before {@code time} (in ms, by Redis's clock), the longest first. */
    List<Place> unsavedBefore(long time, int most) {
        var names = gate.ask(() -> redis.opsForZSet().rangeByScore(UNSAVED, 0, time - 1, 0, most));
        return names.stream().map(Place::read).flatMap(Optional::stream).toList();
    }

    long now() {
        return gate.ask(() -> redis.execute((RedisCallback<Long>)
                c -> c.serverCommands().time(TimeUnit.MILLISECONDS)));
    }

    /** After these were sent to Postgres: {@code there} is what it has now. How many are safe. */
    long settle(List<Place> sent, Map<Place, Position> there) {
        var keys = Stream.concat(Stream.of(UNSAVED), sent.stream().map(LivePositions::key)).toList();
        var arguments = new ArrayList<Object>(List.of(ttl()));
        for (var place : sent) {
            var saved = there.get(place);
            arguments.add(place.member());
            arguments.add(saved == null ? "" : Long.toString(saved.viewing()));
            arguments.add(saved == null ? "" : Long.toString(saved.order()));
        }
        return gate.ask(() -> redis.execute(SETTLE, keys, arguments.toArray()));
    }

    private static String ttl() {
        return Long.toString(KEPT.toSeconds());
    }

    private static String key(Place place) {
        return "position:" + place.member();
    }
}
