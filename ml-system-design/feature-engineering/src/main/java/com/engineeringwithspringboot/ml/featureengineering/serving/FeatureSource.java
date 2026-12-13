package com.engineeringwithspringboot.ml.featureengineering.serving;

import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;

/**
 * Episode 1: where the serving path gets a post's inputs, and how fresh they are. Beans are named by their
 * {@code ?source=} key: {@code streaming}, {@code daily-batch}.
 */
public interface FeatureSource {

    RawInputs read(String post, long at);
}
