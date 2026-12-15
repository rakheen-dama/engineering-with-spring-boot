package com.engineeringwithspringboot.ml.featureengineering.serving;

/**
 * Episode 6: the code that turns what the online store holds into the model's columns. Beans are named by their
 * {@code ?features=} key: {@code shared-spec}, {@code duplicated}.
 */
public interface OnlineFeatures {

    float[] columns(String post, long at);
}
