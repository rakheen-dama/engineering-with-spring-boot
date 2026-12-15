package com.engineeringwithspringboot.ml.featureengineering.serving;

import com.engineeringwithspringboot.ml.featureengineering.store.OnlineStore;
import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import org.springframework.stereotype.Component;

/** Episode 1, the fix: every event updates the online store as it happens; a read sees the last second. */
@Component("streaming")
public class StreamingSource implements FeatureSource {

    private final OnlineStore store;

    public StreamingSource(OnlineStore store) {
        this.store = store;
    }

    @Override
    public RawInputs read(String post, long at) {
        return store.read(post, at);
    }
}
