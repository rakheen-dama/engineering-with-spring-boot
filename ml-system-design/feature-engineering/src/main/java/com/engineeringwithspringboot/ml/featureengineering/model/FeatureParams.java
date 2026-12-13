package com.engineeringwithspringboot.ml.featureengineering.model;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * feature_params.json: what training fitted (smoothing priors, means, standard deviations), the column order, the
 * flag threshold, and the training distribution of the input the drift guard watches.
 */
public record FeatureParams(List<String> columns, Map<String, Fitted> features, double threshold,
                            DriftReference driftReference) {

    /** NaN where a feature has no such parameter. */
    public record Fitted(double prior, double mean, double std) {}

    /** Bin edges (deciles of training) and the share of training rows in each of the edges.length + 1 bins. */
    public record DriftReference(String input, double[] edges, double[] expected) {}

    public Fitted of(String feature) {
        return features.get(feature);
    }

    public static FeatureParams load(InputStream json) throws IOException {
        try (json) {
            JsonNode root = JsonMapper.builder().build().readTree(json);
            var fitted = new HashMap<String, Fitted>();
            root.get("features").properties().forEach(e -> fitted.put(e.getKey(), new Fitted(
                    value(e.getValue(), "prior"), value(e.getValue(), "mean"), value(e.getValue(), "std"))));
            JsonNode drift = root.get("drift_reference");
            return new FeatureParams(
                    root.get("columns").valueStream().map(JsonNode::asString).toList(), fitted,
                    root.get("threshold").asDouble(),
                    new DriftReference(drift.get("input").asString(), doubles(drift.get("edges")),
                            doubles(drift.get("expected"))));
        }
    }

    private static double value(JsonNode node, String field) {
        return node.has(field) ? node.get(field).asDouble() : Double.NaN;
    }

    private static double[] doubles(JsonNode array) {
        return array.valueStream().mapToDouble(JsonNode::asDouble).toArray();
    }
}
