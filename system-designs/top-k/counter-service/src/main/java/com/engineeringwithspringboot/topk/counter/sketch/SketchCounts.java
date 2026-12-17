package com.engineeringwithspringboot.topk.counter.sketch;

import com.engineeringwithspringboot.topk.counter.CounterProperties;
import com.engineeringwithspringboot.topk.counter.consume.Flush;
import com.engineeringwithspringboot.topk.counter.store.Counts;
import com.engineeringwithspringboot.topk.counter.window.Buckets;
import com.engineeringwithspringboot.topk.counter.window.Ranked;
import com.engineeringwithspringboot.topk.counter.window.Window;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.springframework.core.io.ClassPathResource;

/**
 * Episode 10: approximate counts. Per window bucket (an hour, a day, a month, all time) one Count-Min Sketch, whose
 * memory is fixed by its error and probability whatever the number of videos, and a sorted set of the {@code keep}
 * videos with the highest estimates (the source's sketch-plus-heap). A flush is one Lua script: sketches, candidates
 * and the partitions' offsets change together, so a replay after a crash is recognised and skipped.
 */
public final class SketchCounts implements Counts {

    private static final List<Window> WINDOWS = List.of(Window.HOUR, Window.DAY, Window.MONTH, Window.ALL_TIME);

    private final RedisCommands<String, String> redis;
    private final String script;
    private final String prefix;
    private final CounterProperties.Cms cms;
    private final int keep;
    private final InstantSource clock;

    public SketchCounts(RedisCommands<String, String> redis, String prefix, CounterProperties.Cms cms, int keep,
                        InstantSource clock) {
        this.redis = redis;
        this.clock = clock;
        this.prefix = prefix;
        this.cms = cms;
        this.keep = keep;
        try {
            this.script = new ClassPathResource("counter-service/sketch-add.lua")
                    .getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public long write(Flush flush) {
        var keys = new ArrayList<String>();
        var args = new ArrayList<String>(List.of(String.valueOf(cms.error()), String.valueOf(cms.probability()),
                String.valueOf(keep), String.valueOf(flush.offsets().size())));
        flush.offsets().forEach((p, o) -> {
            args.add(String.valueOf(p));
            args.add(String.valueOf(o));
        });
        keys.add(prefix + "offsets");
        for (var window : WINDOWS) {
            for (var bucket : byBucket(flush, grain(window)).entrySet()) {
                var ttl = ttl(window, bucket.getKey());
                if (ttl.isNegative()) {
                    continue;   // a bucket past its retention: nobody reads it, and making it would cost a sketch
                }
                keys.add(sketchKey(window, bucket.getKey()));
                keys.add(candidatesKey(window, bucket.getKey()));
                args.add(String.valueOf(bucket.getValue().size()));
                args.add(String.valueOf(ttl.toSeconds()));
                args.add(window == Window.ALL_TIME ? "8" : "4");
                bucket.getValue().forEach((video, n) -> {
                    args.add(video);
                    args.add(String.valueOf(n));
                });
            }
        }
        Long applied = redis.eval(script, ScriptOutputType.INTEGER, keys.toArray(String[]::new),
                args.toArray(String[]::new));
        return applied == 1 ? keys.size() - 1 : 0;
    }

    private static Map<Instant, Map<String, Long>> byBucket(Flush flush, UnaryOperator<Instant> grain) {
        var buckets = new LinkedHashMap<Instant, Map<String, Long>>();
        flush.deltas().by(grain).forEach((b, n) ->
                buckets.computeIfAbsent(b.bucket(), x -> new HashMap<>()).merge(b.videoId(), n, Long::sum));
        return buckets;
    }

    private static UnaryOperator<Instant> grain(Window window) {
        return switch (window) {
            case HOUR -> Buckets::hour;
            case DAY -> Buckets::day;
            case MONTH -> Buckets::month;
            default -> t -> Instant.EPOCH;
        };
    }

    /**
     * How long a bucket's keys live: until some time after its window has passed (an hour's 2 h, a day's 2 days, a
     * month's 32 days), by this service's clock. Zero for all time (never expires); negative for a bucket already past
     * that, which isn't written at all (old views still count for all time).
     */
    private Duration ttl(Window window, Instant bucket) {
        var end = switch (window) {
            case HOUR -> bucket.plus(Duration.ofHours(3));
            case DAY -> bucket.plus(Duration.ofDays(3));
            case MONTH -> bucket.atZone(ZoneOffset.UTC).plusMonths(1).toInstant().plus(Duration.ofDays(32));
            default -> null;
        };
        if (end == null) {
            return Duration.ZERO;
        }
        var left = Duration.between(clock.instant(), end);
        if (!left.isPositive()) {
            return Duration.ofSeconds(-1);
        }
        return left.compareTo(Duration.ofSeconds(1)) < 0 ? Duration.ofSeconds(1) : left;
    }

    public String sketchKey(Window window, Instant bucket) {
        return prefix + "cms:" + window.key() + ":" + bucket.getEpochSecond();
    }

    public String candidatesKey(Window window, Instant bucket) {
        return prefix + "top:" + window.key() + ":" + bucket.getEpochSecond();
    }

    @Override
    public Map<Integer, Long> positions(Collection<Integer> partitions) {
        var positions = new HashMap<Integer, Long>();
        redis.hgetall(prefix + "offsets").forEach((p, o) -> positions.put(Integer.parseInt(p), Long.parseLong(o)));
        positions.keySet().retainAll(partitions);
        return positions;
    }

    @Override
    public void prepare(Instant now) {
    }

    @Override
    public List<Window> windows() {
        return WINDOWS;
    }

    @Override
    public List<Ranked> top(Window window, Instant now, int k) {
        var bucket = window == Window.ALL_TIME ? Instant.EPOCH : window.bounds(now).start();
        return redis.zrangeWithScores(candidatesKey(window, bucket), 0, k - 1).stream()   // scored -estimate
                .map(s -> new Ranked(s.getValue(), (long) -s.getScore()))
                .toList();
    }

    @Override
    public List<Explained> explain(Window window, Instant now, int k) {
        return List.of();
    }
}
