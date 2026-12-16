package com.engineeringwithspringboot.ml.harmfulcontent.store;

import io.lettuce.core.KeyValue;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.stereotype.Component;

/**
 * The online store, in Redis. Writes arrive as things happen: a creator registers, a post is uploaded, activity on
 * a post (views, reports, negative reactions since the last update). Counters are cumulative; a removed post stops
 * counting (it is no longer served).
 *
 * <p>Scores owed are counted, so a score that fails (the model threw, the process died) is completed by the next
 * request about the post: {@code due} counts scores that became due, {@code done} is the highest of those a recorded
 * score covered, and a score is pending while due > done. A score covers the due count it read when it started, so
 * finishing it never hides a score that became due while it ran.
 *
 * <pre>
 * hc:creator:{c}       hash    followers, created_at, graph (Base64 float32)
 * hc:post:{p}          hash    creator, uploaded_at, text, image (Base64 float32), views, reports, negatives,
 *                              removed_at (absent while live), requests, heavy, light, due, done
 * hc:embedding:{v}:{sha}  string  a content embedding: encoder version, content hash (episode 11b's cache)
 * </pre>
 */
@Component
public class OnlineStore {

    /** Creates a post with all its fields at once, or nothing if the id is taken (returns 0). */
    private static final String CREATE_POST = """
            if redis.call('EXISTS', KEYS[1]) == 1 then return 0 end
            redis.call('HSET', KEYS[1], unpack(ARGV))
            return 1
            """;

    /**
     * Adds activity, and a due score if the caller's trigger policy said so, in one step, provided the counters are
     * still the ones the caller decided on (else returns {0}: read again). Returns {1, due, done}; {-1} once removed;
     * {} if unknown.
     */
    private static final String ADD_ACTIVITY = """
            if redis.call('EXISTS', KEYS[1]) == 0 then return {} end
            if redis.call('HEXISTS', KEYS[1], 'removed_at') == 1 then return {-1} end
            local now = redis.call('HMGET', KEYS[1], 'views', 'reports', 'negatives')
            if now[1] ~= ARGV[1] or now[2] ~= ARGV[2] or now[3] ~= ARGV[3] then return {0} end
            redis.call('HINCRBY', KEYS[1], 'views', ARGV[4])
            redis.call('HINCRBY', KEYS[1], 'reports', ARGV[5])
            redis.call('HINCRBY', KEYS[1], 'negatives', ARGV[6])
            local due = redis.call('HINCRBY', KEYS[1], 'due', ARGV[7])
            return {1, due, tonumber(redis.call('HGET', KEYS[1], 'done'))}
            """;

    /**
     * Records one score request and the model runs it took; the score covers due scores up to the generation it
     * started from; removes the post if told to (once).
     */
    private static final String RECORD_SCORE = """
            redis.call('HINCRBY', KEYS[1], 'requests', 1)
            redis.call('HINCRBY', KEYS[1], 'heavy', ARGV[1])
            redis.call('HINCRBY', KEYS[1], 'light', ARGV[2])
            if tonumber(redis.call('HGET', KEYS[1], 'done')) < tonumber(ARGV[4]) then
              redis.call('HSET', KEYS[1], 'done', ARGV[4])
            end
            if ARGV[3] ~= '' and redis.call('HEXISTS', KEYS[1], 'removed_at') == 0 then
              redis.call('HSET', KEYS[1], 'removed_at', ARGV[3])
            end
            return 1
            """;

    /** Counters before and after one activity update (what a trigger policy decides on). */
    public record Activity(long viewsBefore, long reportsBefore, long negativesBefore, long views, long reports,
                           long negatives) {}

    /** A post's counters and score bookkeeping, as read. */
    public record Counters(long views, long reports, long negatives, boolean removed) {}

    /** What {@link #addActivity} did. */
    public enum Applied { ADDED, CHANGED_MEANWHILE, REMOVED }

    /** The outcome of {@link #addActivity}; {@code pendingScore} is meaningful when ADDED. */
    public record ActivityResult(Applied applied, boolean pendingScore) {}

    private final RedisCommands<String, String> redis;

    public OnlineStore(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    public void registerCreator(Creator c) {
        redis.hset(creatorKey(c.id()), Map.of("followers", Long.toString(c.followers()),
                "created_at", Long.toString(c.createdAt()), "graph", Floats.encode(c.graphEmbedding())));
    }

    /** Stores a new post with zeroed counters, all at once, one score due if {@code scoreDue}. False if the id is taken. */
    public boolean uploadPost(String post, String creator, long uploadedAt, float[] text, float[] image,
                              boolean scoreDue) {
        if (!redis.exists(creatorKey(creator)).equals(1L)) throw new NoSuchElementException("creator " + creator);
        var fields = new ArrayList<>(List.of("creator", creator, "uploaded_at", Long.toString(uploadedAt),
                "text", Floats.encode(text), "image", Floats.encode(image)));
        for (String counter : List.of("views", "reports", "negatives", "requests", "heavy", "light", "done")) {
            fields.addAll(List.of(counter, "0"));
        }
        fields.addAll(List.of("due", scoreDue ? "1" : "0"));
        Long created = redis.eval(CREATE_POST, ScriptOutputType.INTEGER, new String[] {postKey(post)},
                fields.toArray(String[]::new));
        return created == 1L;
    }

    public Counters counters(String post) {
        List<KeyValue<String, String>> h = redis.hmget(postKey(post), "creator", "views", "reports", "negatives",
                "removed_at");
        if (!h.getFirst().hasValue()) throw new NoSuchElementException("post " + post);
        return new Counters(Long.parseLong(h.get(1).getValue()), Long.parseLong(h.get(2).getValue()),
                Long.parseLong(h.get(3).getValue()), h.get(4).hasValue());
    }

    /**
     * Adds activity to a live post, and one due score if {@code scoreDue}, in one step, if its counters still equal
     * {@code before}; else changes nothing and says so (the caller reads again and decides again).
     */
    public ActivityResult addActivity(String post, Counters before, long views, long reports, long negatives,
                                      boolean scoreDue) {
        List<Long> out = redis.eval(ADD_ACTIVITY, ScriptOutputType.MULTI, new String[] {postKey(post)},
                Long.toString(before.views()), Long.toString(before.reports()), Long.toString(before.negatives()),
                Long.toString(views), Long.toString(reports), Long.toString(negatives), scoreDue ? "1" : "0");
        if (out.isEmpty()) throw new NoSuchElementException("post " + post);
        if (out.getFirst() == -1L) return new ActivityResult(Applied.REMOVED, false);
        if (out.getFirst() == 0L) return new ActivityResult(Applied.CHANGED_MEANWHILE, false);
        return new ActivityResult(Applied.ADDED, out.get(1) > out.get(2));
    }

    /** Records a score that started when the post's due count was {@code generation}. */
    public void recordScore(String post, long generation, boolean heavy, boolean light, Long removeAt) {
        redis.eval(RECORD_SCORE, ScriptOutputType.INTEGER, new String[] {postKey(post)},
                heavy ? "1" : "0", light ? "1" : "0", removeAt == null ? "" : Long.toString(removeAt),
                Long.toString(generation));
    }

    public Post post(String id) {
        Map<String, String> h = redis.hgetall(postKey(id));
        if (h.isEmpty()) throw new NoSuchElementException("post " + id);
        return new Post(id, h.get("creator"), Long.parseLong(h.get("uploaded_at")), Floats.decode(h.get("text")),
                Floats.decode(h.get("image")), number(h, "views"), number(h, "reports"), number(h, "negatives"),
                h.containsKey("removed_at") ? Long.valueOf(h.get("removed_at")) : null,
                number(h, "requests"), number(h, "heavy"), number(h, "light"), number(h, "due"), number(h, "done"));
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
        redis.set("hc:embedding:" + contentHash, Floats.encode(embedding));   // contentHash carries the encoder version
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
