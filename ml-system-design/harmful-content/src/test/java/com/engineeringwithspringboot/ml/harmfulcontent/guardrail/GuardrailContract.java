package com.engineeringwithspringboot.ml.harmfulcontent.guardrail;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.harmfulcontent.HarmfulContentTest;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Options;
import com.engineeringwithspringboot.ml.harmfulcontent.support.ReplayData;
import com.engineeringwithspringboot.ml.harmfulcontent.support.Replayer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 10: one threshold, many chances. Re-scoring (episode 9) asks the model about a post up to a dozen times, and
 * one score over the threshold removes it. The test week is replayed with re-scoring on.
 *
 * <p>Contract: at least {@value #MIN_PRECISION} of removals are harmful posts (the guardrail), while still removing
 * at least {@value #MIN_RECALL} of harmful posts (no passing by removing nothing).
 */
@HarmfulContentTest
abstract class GuardrailContract {

    static final double MIN_PRECISION = 0.95;
    static final double MIN_RECALL = 0.50;

    @Autowired Replayer replayer;

    abstract String threshold();

    abstract String pythonRun();

    @Test
    void removalsStay95PercentRight() throws Exception {
        var r = replayer.run(Options.of("retrigger", threshold(), "heavy-only", "content-cache"));
        System.out.printf("%s: %s%n", threshold(), r.describe());
        assertThat(r.precision()).as("precision of removals (threshold %s)", threshold())
                .isGreaterThanOrEqualTo(MIN_PRECISION);
        assertThat(r.recall()).as("recall (threshold %s)", threshold()).isGreaterThanOrEqualTo(MIN_RECALL);
        assertThat(r.removed()).as("Java removed what Python's replay removed")
                .isEqualTo(ReplayData.load().expected().get(pythonRun()).removed().keySet());
    }
}
