package com.engineeringwithspringboot.ml.harmfulcontent.model;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * feature_params.json: what training fitted (rate priors, means, standard deviations), the column order, the
 * content dimensions, and the calibration: removal thresholds on the harm logit and the live prior.
 */
public record FeatureParams(List<String> columns, Map<String, Fitted> features, int textDim, int imageDim,
                            Thresholds thresholds, double priorShift) {

    /** NaN where a feature has no such parameter. */
    public record Fitted(double prior, double mean, double std) {}

    /**
     * Harm-logit thresholds. {@code perScore}: calibrated for one score per post, at upload. {@code sequence}:
     * calibrated on removals (each post's highest score over its re-scores). {@code lightSequence}: the light
     * model's own removal threshold. {@code lightFilter}: below it, the cascade doesn't run the heavy model.
     */
    public record Thresholds(double perScore, double sequence, double lightSequence, double lightFilter) {}

    public Fitted of(String feature) {
        return features.get(feature);
    }

    public static FeatureParams load(InputStream json) throws IOException {
        try (json) {
            JsonNode root = JsonMapper.builder().build().readTree(json);
            var fitted = new HashMap<String, Fitted>();
            root.get("features").properties().forEach(e -> fitted.put(e.getKey(), new Fitted(
                    value(e.getValue(), "prior"), value(e.getValue(), "mean"), value(e.getValue(), "std"))));
            JsonNode t = root.get("thresholds");
            return new FeatureParams(root.get("columns").valueStream().map(JsonNode::asString).toList(), fitted,
                    root.get("text_dim").asInt(), root.get("image_dim").asInt(),
                    new Thresholds(t.get("per_score").asDouble(), t.get("sequence").asDouble(),
                            t.get("light_sequence").asDouble(), t.get("light_filter").asDouble()),
                    root.get("prior_shift").asDouble());
        }
    }

    private static double value(JsonNode node, String field) {
        return node.has(field) ? node.get(field).asDouble() : Double.NaN;
    }
}
