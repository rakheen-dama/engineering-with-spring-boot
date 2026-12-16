package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureParams.Thresholds;
import org.springframework.stereotype.Component;

/**
 * The threshold calibrated on removals: on a labelled week replayed through the same triggers, 97.5% of the posts
 * whose highest score crossed it were harmful.
 */
@Component("sequence")
class Sequence implements RemovalThreshold {

    @Override
    public double of(Thresholds thresholds) {
        return thresholds.sequence();
    }
}
