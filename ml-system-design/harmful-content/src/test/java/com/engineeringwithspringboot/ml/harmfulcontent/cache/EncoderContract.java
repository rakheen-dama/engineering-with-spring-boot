package com.engineeringwithspringboot.ml.harmfulcontent.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.harmfulcontent.HarmfulContentTest;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Options;
import com.engineeringwithspringboot.ml.harmfulcontent.support.ReplayData;
import com.engineeringwithspringboot.ml.harmfulcontent.support.Replayer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 11b: encode once. The encoder (the content towers) reads only the content, and the content of a post never
 * changes: re-scoring a post, or scoring a repost of the same bytes, needs the same embedding. The test week is replayed
 * through the served system (re-scoring, cascade); encoder runs are counted.
 *
 * <p>Contract: the encoder runs at most once per distinct content that reached the heavy model.
 */
@HarmfulContentTest
abstract class EncoderContract {

    @Autowired Replayer replayer;

    abstract String embeddings();

    @Test
    void eachContentIsEncodedOnce() throws Exception {
        var r = replayer.run(Options.of("retrigger", "sequence", "cascade", embeddings()));
        System.out.printf("%s: %s (unweighted heavy runs in the sample: %d)%n", embeddings(), r.describe(),
                r.outcomes().stream().mapToLong(o -> o.state().heavyCalls()).sum());
        assertThat(r.encoderRuns()).as("encoder runs (%s)", embeddings())
                .isLessThanOrEqualTo(r.distinctContentsScored());
        assertThat(r.removed()).as("Java removed what Python's replay removed")
                .isEqualTo(ReplayData.load().expected().get("cascade").removed().keySet());
        assertThat(r.encoderRuns()).as("Python counted the same distinct contents")
                .isEqualTo(ReplayData.load().expected().get("cascade").encoderRunsCached());
    }
}
