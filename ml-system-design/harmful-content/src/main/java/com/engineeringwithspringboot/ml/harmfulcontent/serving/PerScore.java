package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureParams.Thresholds;
import org.springframework.stereotype.Component;

/**
 * ❌ The threshold calibrated for one score per post, at upload: 97.5% of the posts above it were harmful. Under
 * re-scoring a benign post gets a dozen chances to cross it.
 */
@Component("per-score")
class PerScore implements RemovalThreshold {

    @Override
    public double of(Thresholds thresholds) {
        return thresholds.perScore();
    }
}
