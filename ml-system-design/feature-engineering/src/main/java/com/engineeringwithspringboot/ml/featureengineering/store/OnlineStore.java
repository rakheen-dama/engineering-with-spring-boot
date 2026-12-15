package com.engineeringwithspringboot.ml.featureengineering.store;

import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.AgeDays;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.Count;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.CreatorDecisions;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.Decayed;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.DeviceCreators;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.Field;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.UtcHour;
import io.lettuce.core.Range;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.ZRange;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * The online store, in Redis. Writes arrive as things happen (a creator registers, a post is uploaded, a view,
 * a report, a moderator decision); {@link #read} assembles a post's inputs as of T, with the windows and half-lives
 * the spec names, so they are the numbers training saw.
 *
 * <p>As of T: event windows, decayed counts (from the event log when T is before the counter's last update) and
 * accounts per device. As of now: the creator's followers and their
 * decided/removed counters (the world keeps followers constant; decisions are counters, not a log). Scoring at a T
 * in the past is exact only for the former; serving scores at "now", where the two agree.
 *
 * <pre>
 * fe:creator:{c}              hash   followers, created_at, device, decided, removed
 * fe:device:{d}:creators      zset   accounts registered on the device, scored by registration time
 * fe:post:{p}                 hash   creator, uploaded_at, content_score (absent if the classifier gave none)
 * fe:posts                    set    every post (the daily batch walks it)
 * fe:post:{p}:{kind}          zset   events of a kind, scored by time (window counts: ZCOUNT)
 * fe:post:{p}:{kind}:decay:{h} hash  a decayed counter: value, and the time it was last decayed to
 * </pre>
 */
@Component
public class OnlineStore {

    /** Decays the stored value to the event's time and adds the event; a late event is decayed to the stored time. */
    private static final String DECAYED_ADD = """
            local value = tonumber(redis.call('HGET', KEYS[1], 'value') or '0')
            local at = tonumber(redis.call('HGET', KEYS[1], 'at') or ARGV[1])
            local now, half_life = tonumber(ARGV[1]), tonumber(ARGV[2])
            if now >= at then
              value = value * math.pow(2, -(now - at) / half_life) + 1
              at = now
            else
              value = value + math.pow(2, -(at - now) / half_life)
            end
            redis.call('HSET', KEYS[1], 'value', string.format('%.17g', value), 'at', string.format('%d', at))
            return 1
            """;

    private final RedisCommands<String, String> redis;
    private final FeatureSpec spec;

    public OnlineStore(RedisCommands<String, String> redis, FeatureSpec spec) {
        this.redis = redis;
        this.spec = spec;
    }

    // --- writes ---------------------------------------------------------------------------------------------

    public void registerCreator(String creator, long followers, long createdAt, String device) {
        redis.hset(creatorKey(creator), Map.of("followers", Long.toString(followers),
                "created_at", Long.toString(createdAt), "device", device));
        redis.zadd(deviceKey(device), createdAt, creator);
    }

    public void uploadPost(String post, String creator, long uploadedAt, Double contentScore) {
        var fields = new HashMap<>(Map.of("creator", creator, "uploaded_at", Long.toString(uploadedAt)));
        if (contentScore != null) fields.put("content_score", Double.toString(contentScore));
        redis.hset(postKey(post), fields);
        redis.sadd("fe:posts", post);
    }

    /** A view or a report. {@code id} keeps two events in the same second apart. */
    public void recordEvent(String post, String kind, long at, String id) {
        redis.zadd(postKey(post) + ":" + kind, at, id);
        for (FeatureSpec.Input input : spec.inputs().values()) {
            if (input instanceof Decayed(String k, long halfLife) && k.equals(kind)) {
                redis.eval(DECAYED_ADD, ScriptOutputType.INTEGER, new String[] {decayKey(post, kind, halfLife)},
                        Long.toString(at), Long.toString(halfLife));
            }
        }
    }

    /** Moderators decided one of the creator's posts. */
    public void recordDecision(String creator, boolean removed) {
        redis.hincrby(creatorKey(creator), "decided", 1);
        redis.hincrby(creatorKey(creator), "removed", removed ? 1 : 0);
    }

    // --- reads ----------------------------------------------------------------------------------------------

    public Set<String> posts() {
        return redis.smembers("fe:posts");
    }

    /** The post's inputs at time {@code at}, as the spec defines them. */
    public RawInputs read(String post, long at) {
        Map<String, String> p = redis.hgetall(postKey(post));
        if (p.isEmpty()) throw new NoSuchElementException("no post " + post);
        Map<String, String> c = redis.hgetall(creatorKey(p.get("creator")));
        // Registration writes created_at; a decision recorded for an unknown creator leaves a hash with counters only.
        if (!c.containsKey("created_at")) {
            throw new NoSuchElementException("no creator " + p.get("creator") + " for post " + post);
        }
        var values = new HashMap<String, Double>();
        spec.inputs().forEach((name, input) -> {
            Double value = switch (input) {
                case Field(String path) -> switch (path) {
                    case "creator.followers" -> number(c.get("followers"));
                    case "post.content_score" -> number(p.get("content_score"));
                    default -> throw new IllegalArgumentException("unknown field " + path);
                };
                case AgeDays(String path) -> (at - Long.parseLong(c.get("created_at"))) / 86_400.0;
                case UtcHour(String path) -> (double) Math.floorMod(Math.floorDiv(Long.parseLong(p.get("uploaded_at")), 3600), 24);
                case Count(String kind, long window) -> (double) redis.zcount(postKey(post) + ":" + kind,
                        Range.from(Range.Boundary.excluding(at - window), Range.Boundary.including(at)));
                case Decayed(String kind, long halfLife) -> decayed(post, kind, halfLife, at);
                case CreatorDecisions(String which) -> {
                    Double n = number(c.get(which));
                    yield n == null ? 0.0 : n;
                }
                case DeviceCreators() -> (double) redis.zcount(deviceKey(c.get("device")),
                        Range.from(Range.Boundary.unbounded(), Range.Boundary.including(at)));
            };
            if (value != null) values.put(name, value);
        });
        return new RawInputs(values);
    }

    /**
     * The decayed count at {@code at}. Serving reads "now", at or after the counter's last update: one hash read, the
     * stored value decayed to {@code at}. For an earlier {@code at} the counter already holds later events, so the sum
     * is taken from the event log instead (events with ts <= at), which is exact but reads every event.
     */
    private double decayed(String post, String kind, long halfLife, long at) {
        Map<String, String> d = redis.hgetall(decayKey(post, kind, halfLife));
        if (d.isEmpty()) return 0.0;
        long last = Long.parseLong(d.get("at"));
        if (at >= last) return Double.parseDouble(d.get("value")) * Math.pow(2, -(at - last) / (double) halfLife);
        double sum = 0;
        for (var e : redis.zrangeWithScores(postKey(post) + ":" + kind,
                ZRange.byScore(Range.from(Range.Boundary.unbounded(), Range.Boundary.including(at))))) {
            sum += Math.pow(2, -(at - e.getScore()) / halfLife);
        }
        return sum;
    }

    private static Double number(String s) {
        return s == null ? null : Double.valueOf(s);
    }

    static String creatorKey(String creator) {
        return "fe:creator:" + creator;
    }

    static String deviceKey(String device) {
        return "fe:device:" + device + ":creators";
    }

    static String postKey(String post) {
        return "fe:post:" + post;
    }

    static String decayKey(String post, String kind, long halfLife) {
        return postKey(post) + ":" + kind + ":decay:" + halfLife;
    }
}
