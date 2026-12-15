package com.engineeringwithspringboot.ml.featureengineering.model;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;

/**
 * features.yaml, the definition Python trained with (train copies it next to the model). The online store reads
 * {@link #inputs()}, the {@code shared-spec} features turn them into columns with {@link #features()}.
 */
public record FeatureSpec(long decisionDelaySeconds, Map<String, Input> inputs, List<Feature> features) {

    /** Where an input comes from, as of the decision time T. */
    public sealed interface Input {}

    /** A stored field: {@code creator.followers} or {@code post.content_score}. */
    public record Field(String path) implements Input {}

    /** (T - created_at) / 86400. */
    public record AgeDays(String path) implements Input {}

    /** (uploaded_at / 3600) mod 24. */
    public record UtcHour(String path) implements Input {}

    /** Events of a kind with T - window < ts <= T. */
    public record Count(String kind, long windowSeconds) implements Input {}

    /** Sum over events of a kind with ts <= T of 2^(-(T - ts) / halfLife). */
    public record Decayed(String kind, long halfLifeSeconds) implements Input {}

    /** The creator's earlier posts moderators decided by T ({@code decided}), or took down ({@code removed}). */
    public record CreatorDecisions(String which) implements Input {}

    /** Accounts registered on the creator's device by T. */
    public record DeviceCreators() implements Input {}

    public record Rate(String numerator, String denominator, double pseudoCount) {}

    /** One feature: an input or a rate, then a transform, buckets or standardization, and a missing rule. */
    public record Feature(String name, String input, Rate rate, String transform, boolean standardize,
                          double[] buckets, boolean missingIndicator) {}

    public static FeatureSpec load(InputStream yaml) throws IOException {
        try (yaml) {
            Map<String, Object> root = new Yaml().load(yaml);
            var inputs = new LinkedHashMap<String, Input>();
            map(root.get("inputs")).forEach((name, source) -> inputs.put(name, input(name, map(source))));
            List<Feature> features = list(root.get("features")).stream().map(f -> feature(map(f))).toList();
            for (Feature f : features) {
                for (String used : f.rate() == null ? List.of(f.input())
                        : List.of(f.rate().numerator(), f.rate().denominator())) {
                    if (!inputs.containsKey(used)) {
                        throw new IllegalArgumentException(f.name() + " uses unknown input " + used);
                    }
                }
            }
            return new FeatureSpec(number(root.get("decision_delay_seconds")).longValue(), inputs, features);
        }
    }

    private static Input input(String name, Map<String, Object> s) {
        if (s.containsKey("field")) return new Field((String) s.get("field"));
        if (s.containsKey("age_days_of")) return new AgeDays((String) s.get("age_days_of"));
        if (s.containsKey("utc_hour_of")) return new UtcHour((String) s.get("utc_hour_of"));
        if (s.containsKey("count")) return new Count((String) s.get("count"), number(s.get("window_seconds")).longValue());
        if (s.containsKey("decayed")) {
            return new Decayed((String) s.get("decayed"), number(s.get("half_life_seconds")).longValue());
        }
        if (s.containsKey("creator_decisions")) return new CreatorDecisions((String) s.get("creator_decisions"));
        if (s.containsKey("device_creators")) return new DeviceCreators();
        throw new IllegalArgumentException("unknown input source for " + name + ": " + s);
    }

    private static Feature feature(Map<String, Object> f) {
        Rate rate = null;
        if (f.containsKey("rate")) {
            Map<String, Object> r = map(f.get("rate"));
            rate = new Rate((String) r.get("numerator"), (String) r.get("denominator"),
                    number(r.get("pseudo_count")).doubleValue());
        }
        double[] buckets = f.containsKey("buckets")
                ? list(f.get("buckets")).stream().mapToDouble(b -> number(b).doubleValue()).toArray() : null;
        return new Feature((String) f.get("name"), (String) f.get("input"), rate, (String) f.get("transform"),
                Boolean.TRUE.equals(f.get("standardize")), buckets, "indicator".equals(f.get("missing")));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return (List<Object>) o;
    }

    private static Number number(Object o) {
        return (Number) o;
    }
}
