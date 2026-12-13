package com.engineeringwithspringboot.ml.featureengineering.support;

import com.engineeringwithspringboot.ml.featureengineering.store.OnlineStore;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * build/ml/test/golden.json: cases Python exported. Each holds the raw log the online store needs and what
 * Python computed from it (inputs, columns, score). {@link #replay} writes a case into an empty store the way
 * production writes would arrive.
 */
public record Golden(double threshold, List<Case> cases) {

    public record Event(String kind, long at) {}

    public record Case(String post, long at, String creator, long followers, long createdAt, String device,
                       long uploadedAt, double contentScore, List<Event> events, List<Boolean> decisions,
                       Map<String, Long> devicePeers, Map<String, Double> inputs, float[] columns, double score,
                       boolean flagged) {}

    public static Golden load() throws IOException {
        JsonNode root = JsonMapper.builder().build().readTree(new ClassPathResource("ml/golden.json").getInputStream());
        List<Case> cases = root.get("cases").valueStream().map(Golden::parse).toList();
        return new Golden(root.get("threshold").asDouble(), cases);
    }

    private static Case parse(JsonNode c) {
        JsonNode creator = c.get("creator");
        var inputs = new HashMap<String, Double>();
        c.get("inputs").properties().forEach(e -> inputs.put(e.getKey(), e.getValue().asDouble()));
        var peers = new HashMap<String, Long>();
        c.get("device_peers").values().forEach(p -> peers.put(p.get(0).asString(), p.get(1).asLong()));
        JsonNode columns = c.get("columns");
        var cols = new float[columns.size()];
        for (int i = 0; i < cols.length; i++) cols[i] = (float) columns.get(i).asDouble();
        return new Case(c.get("post").asString(), c.get("at").asLong(), creator.get("id").asString(),
                creator.get("followers").asLong(), creator.get("created_at").asLong(), creator.get("device").asString(),
                c.get("uploaded_at").asLong(), c.get("content_score").asDouble(),
                c.get("events").valueStream().map(e -> new Event(e.get(0).asString(), e.get(1).asLong()))
                        .sorted(Comparator.comparingLong(Event::at)).toList(),
                c.get("creator_decisions").valueStream().map(d -> d.get(1).asBoolean()).toList(),
                peers, inputs, cols, c.get("score").asDouble(), c.get("flagged").asBoolean());
    }

    /** Empties the store, then writes the case: accounts, the post, its events in time order, the decisions. */
    public static void replay(Case c, OnlineStore store, RedisCommands<String, String> redis) {
        redis.flushall();
        store.registerCreator(c.creator(), c.followers(), c.createdAt(), c.device());
        c.devicePeers().forEach((peer, created) -> store.registerCreator(peer, 0, created, c.device()));
        store.uploadPost(c.post(), c.creator(), c.uploadedAt(), c.contentScore());
        for (int i = 0; i < c.events().size(); i++) {
            Event e = c.events().get(i);
            store.recordEvent(c.post(), e.kind(), e.at(), "e" + i);
        }
        c.decisions().forEach(removed -> store.recordDecision(c.creator(), removed));
    }
}
