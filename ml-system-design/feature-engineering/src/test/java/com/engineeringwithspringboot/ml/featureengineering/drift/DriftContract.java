package com.engineeringwithspringboot.ml.featureengineering.drift;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.featureengineering.FeatureEngineeringTest;
import com.engineeringwithspringboot.ml.featureengineering.serving.DriftGuard;
import com.engineeringwithspringboot.ml.featureengineering.serving.Scorer;
import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import com.engineeringwithspringboot.ml.featureengineering.support.Traffic;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8: drift without an adversary. Test-week traffic (Python's export: each post's inputs at T) is served in
 * upload order. Halfway through, the upstream content classifier ships a new version that reports percentages:
 * 31.0 where it used to say 0.31. Nobody tells the feature team.
 *
 * <p>Contract: the share of posts flagged after the change is at most {@value #MAX_FLAG_RATIO} times the share
 * flagged before it.
 */
@FeatureEngineeringTest
abstract class DriftContract {

    static final double MAX_FLAG_RATIO = 1.5;
    static final String UPSTREAM = "content_score";

    @Autowired Scorer scorer;
    @Autowired Map<String, DriftGuard> guards;

    Traffic traffic;
    int change;

    abstract String guard();

    @BeforeEach
    void load() throws Exception {
        traffic = Traffic.load();
        change = traffic.inputs().size() / 2;
        guards.get(guard()).reset();
    }

    /** Serves the traffic through the guard under test; returns each post's flag. */
    boolean[] serve() {
        DriftGuard guard = guards.get(guard());
        List<RawInputs> inputs = traffic.inputs();
        var flagged = new boolean[inputs.size()];
        for (int i = 0; i < inputs.size(); i++) {
            RawInputs in = inputs.get(i);
            if (i >= change) in = in.with(UPSTREAM, in.get(UPSTREAM) * 100);
            flagged[i] = scorer.score(guard.check(in)).flagged();
        }
        return flagged;
    }

    static double share(boolean[] flags, int from, int to) {
        int n = 0;
        for (int i = from; i < to; i++) if (flags[i]) n++;
        return (double) n / (to - from);
    }

    @Test
    void flagRateHoldsAfterAnUpstreamUnitChange() {
        boolean[] flagged = serve();
        double before = share(flagged, 0, change), after = share(flagged, change, flagged.length);
        System.out.printf("%s: flagged %.1f%% before the change, %.1f%% after%n", guard(), 100 * before, 100 * after);
        assertThat(after)
                .as("%s: share flagged after the unit change (before: %.3f)", guard(), before)
                .isLessThanOrEqualTo(MAX_FLAG_RATIO * before);
    }
}
