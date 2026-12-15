package com.engineeringwithspringboot.ml.featureengineering.skew;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.featureengineering.FeatureEngineeringTest;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureParams;
import com.engineeringwithspringboot.ml.featureengineering.serving.Scorer;
import com.engineeringwithspringboot.ml.featureengineering.store.OnlineStore;
import com.engineeringwithspringboot.ml.featureengineering.support.Golden;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 6: training/serving skew. Python exported golden cases: the raw log of a post (its events, the creator's
 * decided posts, the accounts on its device), and the score its offline features gave. Each case is written into
 * an empty online store the way production writes arrive, then scored through the online features under test and
 * the ONNX model.
 *
 * <p>Contract: every case scores within {@value #TOLERANCE} of Python's score.
 */
@FeatureEngineeringTest
abstract class ParityContract {

    static final double TOLERANCE = 1e-5;

    @Autowired OnlineStore store;
    @Autowired Scorer scorer;
    @Autowired FeatureParams params;
    @Autowired RedisCommands<String, String> redis;

    abstract String features();

    @Test
    void scoresMatchTrainingOnEveryGoldenCase() throws Exception {
        Golden golden = Golden.load();
        double worst = 0;
        Golden.Case worstCase = null;
        float[] worstColumns = null;
        int flips = 0;
        for (Golden.Case c : golden.cases()) {
            Golden.replay(c, store, redis);
            Scorer.Score s = scorer.scoreWith(features(), c.post(), c.at());
            double diff = Math.abs(s.probability() - c.score());
            assertThat(Double.isFinite(diff)).as("%s: %s scored %s (python %s)", features(), c.post(), s.probability(), c.score())
                    .isTrue();
            if (s.flagged() != c.flagged()) flips++;
            if (diff > worst) {
                worst = diff;
                worstCase = c;
                worstColumns = s.columns();
            }
        }
        System.out.printf("%s: max |score - python| %.2e over %d cases; %d flag decisions differ%n",
                features(), worst, golden.cases().size(), flips);
        assertThat(worst)
                .as("%s: worst case %s differs by %.4f (%d of %d flag decisions flip); columns that differ: %s",
                        features(), worstCase == null ? "-" : worstCase.post(), worst, flips, golden.cases().size(),
                        worstCase == null ? "-" : differing(worstCase.columns(), worstColumns))
                .isLessThanOrEqualTo(TOLERANCE);
    }

    private String differing(float[] python, float[] java) {
        var out = new ArrayList<String>();
        for (int i = 0; i < python.length; i++) {
            if (Math.abs(python[i] - java[i]) > 1e-4) {
                out.add("%s python %.4f java %.4f".formatted(params.columns().get(i), python[i], java[i]));
            }
        }
        return out.toString();
    }
}
