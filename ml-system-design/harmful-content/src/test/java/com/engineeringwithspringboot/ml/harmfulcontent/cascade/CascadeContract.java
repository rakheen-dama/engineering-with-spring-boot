package com.engineeringwithspringboot.ml.harmfulcontent.cascade;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.harmfulcontent.HarmfulContentTest;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Options;
import com.engineeringwithspringboot.ml.harmfulcontent.support.ReplayData;
import com.engineeringwithspringboot.ml.harmfulcontent.support.Replayer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 11: paying for the heavy model. Re-scoring multiplies score requests (about 3.7 per post); the heavy model
 * (encoder + head) is the cost. The test week is replayed with re-scoring and the removal-calibrated threshold.
 *
 * <p>Contract: the heavy model runs on at most {@value #MAX_HEAVY_SHARE} of score requests, and at least
 * {@value #MIN_RECALL} of harmful posts are removed, at the guardrail's precision.
 */
@HarmfulContentTest
abstract class CascadeContract {

    static final double MAX_HEAVY_SHARE = 0.30;
    static final double MIN_RECALL = 0.50;
    static final double MIN_PRECISION = 0.95;

    @Autowired Replayer replayer;

    abstract String scoring();

    abstract String pythonRun();

    @Test
    void theHeavyModelRunsOnFewRequestsAndStillCatchesHarm() throws Exception {
        var r = replayer.run(Options.of("retrigger", "sequence", scoring(), "content-cache"));
        double heavyShare = (double) r.heavyCalls() / r.requests();
        System.out.printf("%s: %s%n", scoring(), r.describe());
        assertThat(heavyShare).as("share of score requests that ran the heavy model (%s)", scoring())
                .isLessThanOrEqualTo(MAX_HEAVY_SHARE);
        assertThat(r.recall()).as("recall (%s)", scoring()).isGreaterThanOrEqualTo(MIN_RECALL);
        assertThat(r.precision()).as("precision (%s)", scoring()).isGreaterThanOrEqualTo(MIN_PRECISION);
        assertThat(r.removed()).as("Java removed what Python's replay removed")
                .isEqualTo(ReplayData.load().expected().get(pythonRun()).removed().keySet());
    }
}
