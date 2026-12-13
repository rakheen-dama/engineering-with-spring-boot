package com.engineeringwithspringboot.ml.featureengineering.serving;

import com.engineeringwithspringboot.ml.featureengineering.model.FeatureParams;
import com.engineeringwithspringboot.ml.featureengineering.model.TakedownModel;
import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Source -> guard -> columns -> model -> flag. Each step is a strategy chosen by key. */
@Service
public class Scorer {

    /** {@code inputs} is null when the columns came from the duplicated code, which never builds them. */
    public record Score(double probability, boolean flagged, float[] columns, RawInputs inputs) {}

    private final Map<String, FeatureSource> sources;
    private final Map<String, DriftGuard> guards;
    private final Map<String, OnlineFeatures> features;
    private final Vectorizer vectorizer;
    private final TakedownModel model;
    private final double threshold;

    public Scorer(Map<String, FeatureSource> sources, Map<String, DriftGuard> guards,
                  Map<String, OnlineFeatures> features, Vectorizer vectorizer, TakedownModel model,
                  FeatureParams params) {
        this.sources = sources;
        this.guards = guards;
        this.features = features;
        this.vectorizer = vectorizer;
        this.model = model;
        this.threshold = params.threshold();
    }

    /** The shared-spec path: inputs from a source, through a guard, into the spec's columns. */
    public Score score(String post, long at, String source, String guard) {
        return score(pick(guards, guard, "guard").check(pick(sources, source, "source").read(post, at)));
    }

    /** Inputs already read (episode 8 replays traffic): columns and model only. */
    public Score score(RawInputs inputs) {
        float[] columns = vectorizer.columns(inputs);
        double p = model.score(columns);
        return new Score(p, p >= threshold, columns, inputs);
    }

    /** Columns from a named {@link OnlineFeatures} implementation (episode 6). */
    public Score scoreWith(String featuresKey, String post, long at) {
        float[] columns = pick(features, featuresKey, "features").columns(post, at);
        double p = model.score(columns);
        return new Score(p, p >= threshold, columns, null);
    }

    private static <T> T pick(Map<String, T> beans, String key, String kind) {
        T bean = beans.get(key);
        if (bean == null) throw new IllegalArgumentException("unknown " + kind + " '" + key + "'; one of " + beans.keySet());
        return bean;
    }
}
