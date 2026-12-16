package com.engineeringwithspringboot.ml.harmfulcontent.triggers;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.harmfulcontent.HarmfulContentTest;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Options;
import com.engineeringwithspringboot.ml.harmfulcontent.support.ReplayData;
import com.engineeringwithspringboot.ml.harmfulcontent.support.Replayer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 9: when to score. The business objective is views of harmful content, and harm gets easier to see the
 * more people are exposed to it: reports and hides arrive with the views. The test week (a weighted sample of it) is
 * replayed through the API; the threshold is the one calibrated for a score at upload.
 *
 * <p>Contract: harmful posts get at most {@value #MAX_HARMFUL_VIEWS_SERVED} of the views they would get if nobody
 * removed them.
 */
@HarmfulContentTest
abstract class TriggerContract {

    static final double MAX_HARMFUL_VIEWS_SERVED = 0.45;

    @Autowired Replayer replayer;

    abstract String trigger();

    /** The name of Python's replay of the same options in replay.json. */
    abstract String pythonRun();

    @Test
    void harmfulPostsGetLessThanHalfTheirViews() throws Exception {
        var r = replayer.run(Options.of(trigger(), "per-score", "heavy-only", "content-cache"));
        System.out.printf("%s: %s%n", trigger(), r.describe());
        assertThat(r.harmfulViewsServed())
                .as("share of harmful posts' views served (trigger %s)", trigger())
                .isLessThanOrEqualTo(MAX_HARMFUL_VIEWS_SERVED);
        assertThat(r.removed()).as("Java removed what Python's replay removed")
                .isEqualTo(ReplayData.load().expected().get(pythonRun()).removed().keySet());
    }
}
