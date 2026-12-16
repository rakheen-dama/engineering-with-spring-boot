package com.engineeringwithspringboot.ml.harmfulcontent.store;

import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.stereotype.Component;

/**
 * The online store, in Redis. Writes arrive as things happen: a creator registers, a post is uploaded, activity on
 * a post (views, reports, negative reactions since the last update). Counters are cumulative; a removed post stops
 * counting (it is no longer served).
 *
 * <pre>
 * hc:creator:{c}       hash    followers, created_at, graph (Base64 float32)
 * hc:post:{p}          hash    creator, uploaded_at, text, image (Base64 float32), views, reports, negatives,
 *                              removed_at (absent while live), requests, heavy, light
 * hc:embedding:{sha}   string  a content embedding, by content hash (episode 11b's cache)
 * </pre>
 */
@Component
public class OnlineStore {

    /** Adds activity to a live post: returns the counters before and after, or {-1} once removed, {} if unknown. */
    private static final String ADD_ACTIVITY = """
            if redis.call('EXISTS', KEYS[1]) == 0 then return {} end
            if redis.call('HEXISTS', KEYS[1], 'removed_at') == 1 then return {-1} end
            local before = redis.call('HMGET', KEYS[1], 'views', 'reports', 'negatives')
            local v = redis.call('HINCRBY', KEYS[1], 'views', ARGV[1])
            local r = redis.call('HINCRBY', KEYS[1], 'reports', ARGV[2])
            local n = redis.call('HINCRBY', KEYS[1], 'negatives', ARGV[3])
            return {tonumber(before[1]), tonumber(before[2]), tonumber(before[3]), v, r, n}
            """;

    /** Records one score request and the model runs it took; removes the post if told to (once). */
    private static final String RECORD_SCORE = """
            redis.call('HINCRBY', KEYS[1], 'requests', 1)
            redis.call('HINCRBY', KEYS[1], 'heavy', ARGV[1])
            redis.call('HINCRBY', KEYS[1], 'light', ARGV[2])
            if ARGV[3] ~= '' and redis.call('HEXISTS', KEYS[1], 'removed_at') == 0 then
              redis.call('HSET', KEYS[1], 'removed_at', ARGV[3])
            end
            return 1
            """;

    /** Counters before and after one activity update. */
    public record Activity(long viewsBefore, long reportsBefore, long negativesBefore, long views, long reports,
                           long negatives) {}

    private final RedisCommands<String, String> redis;

    public OnlineStore(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    public void registerCreator(Creator c) {
        redis.hset(creatorKey(c.id()), Map.of("followers", Long.toString(c.followers()),
                "created_at", Long.toString(c.createdAt()), "graph", Floats.encode(c.graphEmbedding())));
    }

    /** Stores a new post with zeroed counters. False if the id is taken. */
    public boolean uploadPost(String post, String creator, long uploadedAt, float[] text, float[] image) {
        if (!redis.exists(creatorKey(creator)).equals(1L)) throw new NoSuchElementException("creator " + creator);
        var fields = new HashMap<String, String>();
        fields.put("creator", creator);
        fields.put("uploaded_at", Long.toString(uploadedAt));
        fields.put("text", Floats.encode(text));
        fields.put("image", Floats.encode(image));
        for (String counter : List.of("views", "reports", "negatives", "requests", "heavy", "light")) {
            fields.put(counter, "0");
        }
        if (!redis.hsetnx(postKey(post), "creator", creator)) return false;
        redis.hset(postKey(post), fields);
        return true;
    }

    /** Null once the post is removed (nothing counts any more). */
    public Activity addActivity(String post, long views, long reports, long negatives) {
        List<Long> out = redis.eval(ADD_ACTIVITY, ScriptOutputType.MULTI, new String[] {postKey(post)},
                Long.toString(views), Long.toString(reports), Long.toString(negatives));
        if (out.isEmpty()) throw new NoSuchElementException("post " + post);
        if (out.size() == 1) return null;
        return new Activity(out.get(0), out.get(1), out.get(2), out.get(3), out.get(4), out.get(5));
    }

    public void recordScore(String post, boolean heavy, boolean light, Long removeAt) {
        redis.eval(RECORD_SCORE, ScriptOutputType.INTEGER, new String[] {postKey(post)},
                heavy ? "1" : "0", light ? "1" : "0", removeAt == null ? "" : Long.toString(removeAt));
    }

    public Post post(String id) {
        Map<String, String> h = redis.hgetall(postKey(id));
        if (h.isEmpty()) throw new NoSuchElementException("post " + id);
        return new Post(id, h.get("creator"), Long.parseLong(h.get("uploaded_at")), Floats.decode(h.get("text")),
                Floats.decode(h.get("image")), number(h, "views"), number(h, "reports"), number(h, "negatives"),
                h.containsKey("removed_at") ? Long.valueOf(h.get("removed_at")) : null,
                number(h, "requests"), number(h, "heavy"), number(h, "light"));
    }

    public Creator creator(String id) {
        Map<String, String> h = redis.hgetall(creatorKey(id));
        if (h.isEmpty()) throw new NoSuchElementException("creator " + id);
        return new Creator(id, Long.parseLong(h.get("followers")), Long.parseLong(h.get("created_at")),
                Floats.decode(h.get("graph")));
    }

    public float[] cachedEmbedding(String contentHash) {
        String v = redis.get("hc:embedding:" + contentHash);
        return v == null ? null : Floats.decode(v);
    }

    public void cacheEmbedding(String contentHash, float[] embedding) {
        redis.set("hc:embedding:" + contentHash, Floats.encode(embedding));
    }

    private static long number(Map<String, String> h, String field) {
        return Long.parseLong(h.getOrDefault(field, "0"));
    }

    private static String creatorKey(String c) {
        return "hc:creator:" + c;
    }

    private static String postKey(String p) {
        return "hc:post:" + p;
    }
}
