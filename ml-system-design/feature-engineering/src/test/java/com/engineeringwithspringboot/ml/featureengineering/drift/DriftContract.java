package com.engineeringwithspringboot.ml.featureengineering.drift;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.featureengineering.FeatureEngineeringTest;
import com.engineeringwithspringboot.ml.featureengineering.serving.DriftGuard;
import com.engineeringwithspringboot.ml.featureengineering.serving.Scorer;
import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import com.engineeringwithspringboot.ml.featureengineering.support.Traffic;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8: drift without an adversary. A test week of traffic (Python's export: each post's inputs at T) is served
 * in upload order. Halfway through, the upstream content classifier ships a new version that reports percentages:
 * 31.0 where it used to say 0.31. Nobody tells the feature team. The same holds for every traffic set: the served
 * model's own world (seed 7) and five others (seeds 0-4).
 *
 * <p>Contract: in every traffic set, the share of posts flagged after the change is at most {@value #MAX_FLAG_RATIO}
 * times the share flagged before it.
 */
@FeatureEngineeringTest
abstract class DriftContract {

    static final double MAX_FLAG_RATIO = 1.5;
    static final String UPSTREAM = "content_score";

    @Autowired Scorer scorer;
    @Autowired Map<String, DriftGuard> guards;

    Map<String, Traffic> traffic;

    abstract String guard();

    @BeforeEach
    void load() throws Exception {
        traffic = Traffic.all();
    }

    static int change(Traffic t) {
        return t.inputs().size() / 2;
    }

    /** Serves one traffic set through the guard under test, from a fresh guard; returns each post's flag. */
    boolean[] serve(Traffic t) {
        DriftGuard guard = guards.get(guard());
        guard.reset();
        List<RawInputs> inputs = t.inputs();
        var flagged = new boolean[inputs.size()];
        for (int i = 0; i < inputs.size(); i++) {
            RawInputs in = inputs.get(i);
            if (i >= change(t)) in = in.with(UPSTREAM, in.get(UPSTREAM) * 100);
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
        var over = new ArrayList<String>();
        traffic.forEach((seed, t) -> {
            boolean[] flagged = serve(t);
            double before = share(flagged, 0, change(t)), after = share(flagged, change(t), flagged.length);
            System.out.printf("%s, seed %s: flagged %.1f%% before the change, %.1f%% after (%.2fx)%n",
                    guard(), seed, 100 * before, 100 * after, after / before);
            if (after > MAX_FLAG_RATIO * before) {
                over.add("seed %s: %.3f before, %.3f after".formatted(seed, before, after));
            }
        });
        assertThat(over).as("%s: traffic sets where the flag rate rose more than %sx after the unit change",
                guard(), MAX_FLAG_RATIO).isEmpty();
    }
}
