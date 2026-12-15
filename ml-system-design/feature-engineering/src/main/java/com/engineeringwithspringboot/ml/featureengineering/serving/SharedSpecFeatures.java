package com.engineeringwithspringboot.ml.featureengineering.serving;

import com.engineeringwithspringboot.ml.featureengineering.store.OnlineStore;
import org.springframework.stereotype.Component;

/**
 * Episode 6, the fix: windows, half-lives, smoothing, buckets and missing rules all come from features.yaml, the
 * file Python trained with, and the fitted numbers from feature_params.json. Nothing is written down twice.
 */
@Component("shared-spec")
public class SharedSpecFeatures implements OnlineFeatures {

    private final OnlineStore store;
    private final Vectorizer vectorizer;

    public SharedSpecFeatures(OnlineStore store, Vectorizer vectorizer) {
        this.store = store;
        this.vectorizer = vectorizer;
    }

    @Override
    public float[] columns(String post, long at) {
        return vectorizer.columns(store.read(post, at));
    }
}
