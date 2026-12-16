package com.engineeringwithspringboot.ml.harmfulcontent.support;

import com.engineeringwithspringboot.ml.harmfulcontent.store.Creator;
import java.io.IOException;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * build/ml/test/golden.json: a post at a moment of its life (what the online store holds then) and what Python
 * computed from it through the exported graphs: columns, content embedding, harm logit, light score.
 */
public record Golden(List<Case> cases) {

    public record Case(String post, Creator creator, long uploadedAt, float[] text, float[] image, long at, long views,
                       long reports, long negatives, float[] columns, float[] embedding, double harmLogit,
                       double lightScore) {}

    public static Golden load() throws IOException {
        return new Golden(Json.read("ml/golden.json").get("cases").valueStream().map(Golden::parse).toList());
    }

    private static Case parse(JsonNode c) {
        JsonNode cr = c.get("creator");
        var creator = new Creator(cr.get("id").asString(), cr.get("followers").asLong(), cr.get("created_at").asLong(),
                Json.floats(cr.get("graph_embedding")));
        return new Case(c.get("id").asString(), creator, c.get("uploaded_at").asLong(), Json.floats(c.get("text")),
                Json.floats(c.get("image")), c.get("at").asLong(), c.get("views").asLong(), c.get("reports").asLong(),
                c.get("negatives").asLong(), Json.floats(c.get("columns")), Json.floats(c.get("embedding")),
                c.get("harm_logit").asDouble(), c.get("light_score").asDouble());
    }
}
