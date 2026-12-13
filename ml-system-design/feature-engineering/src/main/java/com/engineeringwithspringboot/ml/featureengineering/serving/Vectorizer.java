package com.engineeringwithspringboot.ml.featureengineering.serving;

import com.engineeringwithspringboot.ml.featureengineering.model.FeatureParams;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec.Feature;
import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import org.springframework.stereotype.Component;

/**
 * Inputs to model columns, by the spec's rules and training's fitted numbers: nothing in here is specific to a
 * feature. Python's features.columns() follows the same rules (features.yaml lists them).
 */
@Component
public class Vectorizer {

    private final FeatureSpec spec;
    private final FeatureParams params;

    public Vectorizer(FeatureSpec spec, FeatureParams params) {
        this.spec = spec;
        this.params = params;
    }

    public float[] columns(RawInputs in) {
        var out = new float[params.columns().size()];
        int i = 0;
        for (Feature f : spec.features()) {
            Double value = rawValue(f, in);
            if (f.buckets() != null) {
                int bucket = 0;
                while (bucket < f.buckets().length && f.buckets()[bucket] <= value) bucket++;
                for (int b = 0; b <= f.buckets().length; b++) out[i++] = b == bucket ? 1f : 0f;
                continue;
            }
            if (f.standardize() && value != null) {
                var fitted = params.of(f.name());
                value = (value - fitted.mean()) / fitted.std();
            }
            if (f.missingIndicator()) {
                out[i++] = value == null ? 0f : value.floatValue();
                out[i++] = value == null ? 1f : 0f;
            } else if (value == null) {
                throw new IllegalArgumentException(f.name() + " is absent and has no missing rule");
            } else {
                out[i++] = value.floatValue();
            }
        }
        return out;
    }

    /** The feature before standardization; null when absent. */
    private Double rawValue(Feature f, RawInputs in) {
        Double value;
        if (f.rate() != null) {
            Double num = in.get(f.rate().numerator()), den = in.get(f.rate().denominator());
            double prior = params.of(f.name()).prior(), c = f.rate().pseudoCount();
            value = f.missingIndicator() && den == 0 ? null : (num + prior * c) / (den + c);
        } else {
            value = in.get(f.input());
        }
        if (value == null || f.transform() == null) return value;
        return switch (f.transform()) {
            case "log1p" -> Math.log1p(value);
            case "log" -> Math.log(value);
            default -> throw new IllegalArgumentException("unknown transform " + f.transform());
        };
    }
}
