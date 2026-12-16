package com.engineeringwithspringboot.ml.harmfulcontent.model;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;

/**
 * features.yaml, the definition Python trained with (train copies it next to the models): when the served model
 * scores a post again ({@link Triggers}), the smoothing of per-view rates, and the head's non-content columns.
 */
public record FeatureSpec(Triggers triggers, double pseudoViews, List<Feature> features) {

    /** Score at upload; again whenever the report count reaches a power of two or the views reach a milestone. */
    public record Triggers(boolean onCreate, String reportCounts, long[] viewCounts) {}

    /**
     * One feature: an input ({@code creator.followers}, {@code post.reports}, ...), optionally per another input
     * and smoothed, a transform ({@code log1p} or {@code log}), standardization; or a vector copied as is.
     */
    public record Feature(String name, String input, String per, boolean smoothed, String transform,
                          boolean standardize, int passthrough) {}

    /** The width of a vector input copied as is ({@code creator.graph_embedding}). */
    public int passthroughWidth(String input) {
        return features.stream().filter(f -> input.equals(f.input()) && f.passthrough() > 0)
                .mapToInt(Feature::passthrough).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no vector input " + input));
    }

    public int columns() {
        return features.stream().mapToInt(f -> f.passthrough() > 0 ? f.passthrough() : 1).sum();
    }

    public static FeatureSpec load(InputStream yaml) throws IOException {
        try (yaml) {
            Map<String, Object> root = new Yaml().load(yaml);
            Map<String, Object> t = map(root.get("triggers"));
            var triggers = new Triggers(Boolean.TRUE.equals(t.get("on_create")), (String) t.get("report_counts"),
                    list(t.get("view_counts")).stream().mapToLong(v -> ((Number) v).longValue()).toArray());
            if (!"doubling".equals(triggers.reportCounts())) {
                throw new IllegalArgumentException("unknown report_counts rule " + triggers.reportCounts());
            }
            double pseudoViews = ((Number) map(root.get("smoothing")).get("pseudo_views")).doubleValue();
            List<Feature> features = list(root.get("features")).stream().map(o -> {
                Map<String, Object> f = map(o);
                return new Feature((String) f.get("name"), (String) f.get("input"), (String) f.get("per"),
                        Boolean.TRUE.equals(f.get("smoothed")), (String) f.get("transform"),
                        Boolean.TRUE.equals(f.get("standardize")),
                        f.containsKey("passthrough") ? ((Number) f.get("passthrough")).intValue() : 0);
            }).toList();
            return new FeatureSpec(triggers, pseudoViews, features);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return (List<Object>) o;
    }
}
