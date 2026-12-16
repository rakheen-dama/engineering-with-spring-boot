package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureParams.Thresholds;

/** Episode 10: which harm-logit threshold removes a post. Beans named by their key (?threshold=). */
public interface RemovalThreshold {

    double of(Thresholds thresholds);
}
