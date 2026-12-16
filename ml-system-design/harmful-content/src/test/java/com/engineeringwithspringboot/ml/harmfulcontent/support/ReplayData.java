package com.engineeringwithspringboot.ml.harmfulcontent.support;

import com.engineeringwithspringboot.ml.harmfulcontent.store.Creator;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * build/ml/test/replay.json: a weighted sample of the test week (every harmful post, every post an option removes or
 * nearly removes at weight 1; one in a hundred of the rest at weight 100), as uploads and activity updates, plus what
 * Python's replay of each option did ({@link Expected}).
 */
public record ReplayData(List<Creator> creators, List<Post> posts, Map<String, Expected> expected) {

    /** One activity update: what arrived since the previous one, by {@code at}. */
    public record Event(long at, long views, long reports, long negatives) {}

    public record Post(String id, String creator, long uploadedAt, float[] text, float[] image, boolean harmful,
                       int weight, long finalViews, List<Event> events) {}

    /** Python's replay of one option combination: the removals (post -> grid index), the summary numbers. */
    public record Expected(Map<String, Integer> removed, double precision, double recall, double harmfulViewsServed,
                           long requests, long heavyCalls, long encoderRunsCached, long encoderRunsUncached) {}

    private static ReplayData cached;

    public static synchronized ReplayData load() throws IOException {
        if (cached != null) return cached;
        JsonNode root = Json.read("ml/replay.json");
        List<Creator> creators = root.get("creators").valueStream().map(c -> new Creator(c.get("id").asString(),
                c.get("followers").asLong(), c.get("created_at").asLong(), Json.floats(c.get("graph_embedding"))))
                .toList();
        List<Post> posts = root.get("posts").valueStream().map(p -> new Post(p.get("id").asString(),
                p.get("creator").asString(), p.get("uploaded_at").asLong(), Json.floats(p.get("text")),
                Json.floats(p.get("image")), p.get("harmful").asBoolean(), p.get("weight").asInt(),
                p.get("final_views").asLong(),
                p.get("events").valueStream().map(e -> new Event(e.get(0).asLong(), e.get(1).asLong(),
                        e.get(2).asLong(), e.get(3).asLong())).toList())).toList();
        var expected = new HashMap<String, Expected>();
        root.get("expected").properties().forEach(e -> {
            JsonNode x = e.getValue();
            var removed = new HashMap<String, Integer>();
            x.get("removed").properties().forEach(r -> removed.put(r.getKey(), r.getValue().asInt()));
            expected.put(e.getKey(), new Expected(removed, x.get("precision").asDouble(), x.get("recall").asDouble(),
                    x.get("harmful_views_served").asDouble(), x.get("requests").asLong(), x.get("heavy_calls").asLong(),
                    x.get("encoder_runs_cached").asLong(), x.get("encoder_runs_uncached").asLong()));
        });
        cached = new ReplayData(creators, posts, expected);
        return cached;
    }
}
