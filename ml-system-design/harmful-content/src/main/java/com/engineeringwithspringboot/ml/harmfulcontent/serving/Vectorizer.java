package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureParams;
import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureSpec;
import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureSpec.Feature;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Creator;
import com.engineeringwithspringboot.ml.harmfulcontent.store.Post;
import org.springframework.stereotype.Component;

/**
 * The head's non-content columns for a post at moment T, from features.yaml and the fitted numbers: the same
 * arithmetic as Python's features.columns (doubles, cast to float32 at the end). Nothing here is feature-specific.
 */
@Component
public class Vectorizer {

    private final FeatureSpec spec;
    private final FeatureParams params;

    public Vectorizer(FeatureSpec spec, FeatureParams params) {
        this.spec = spec;
        this.params = params;
        if (spec.columns() != params.columns().size()) {
            throw new IllegalStateException("spec has " + spec.columns() + " columns, params " + params.columns().size());
        }
    }

    public float[] columns(Creator creator, Post post, long at) {
        float[] out = new float[spec.columns()];
        int i = 0;
        for (Feature f : spec.features()) {
            if (f.passthrough() > 0) {
                float[] v = vector(f.input(), creator);
                System.arraycopy(v, 0, out, i, f.passthrough());
                i += f.passthrough();
                continue;
            }
            FeatureParams.Fitted fitted = params.of(f.name());
            double v = scalar(f.input(), creator, post, at);
            if (f.smoothed()) {
                v = (v + fitted.prior() * spec.pseudoViews()) / (scalar(f.per(), creator, post, at) + spec.pseudoViews());
            }
            if ("log1p".equals(f.transform())) v = Math.log1p(v);
            else if ("log".equals(f.transform())) v = Math.log(v);
            if (f.standardize()) v = (v - fitted.mean()) / fitted.std();
            out[i++] = (float) v;
        }
        return out;
    }

    private static double scalar(String input, Creator c, Post p, long at) {
        return switch (input) {
            case "creator.followers" -> c.followers();
            case "creator.account_age_days" -> (at - c.createdAt()) / 86_400.0;
            case "post.views" -> p.views();
            case "post.reports" -> p.reports();
            case "post.negatives" -> p.negatives();
            default -> throw new IllegalArgumentException("unknown input " + input);
        };
    }

    private static float[] vector(String input, Creator c) {
        if (!"creator.graph_embedding".equals(input)) throw new IllegalArgumentException("unknown vector " + input);
        return c.graphEmbedding();
    }
}
