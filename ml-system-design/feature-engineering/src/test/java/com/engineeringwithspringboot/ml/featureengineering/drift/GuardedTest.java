package com.engineeringwithspringboot.ml.featureengineering.drift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.ml.featureengineering.serving.PsiGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class GuardedTest extends DriftContract {

    static final int MAX_VALUES_TO_TRIP = 100;

    @Autowired PsiGuard psi;

    @Override
    String guard() {
        return "guarded";
    }

    @Test
    void tripsSoonAfterTheChangeAndNotBefore() {
        traffic.forEach((seed, t) -> {
            serve(t);
            System.out.printf("seed %s: guard tripped %d values after the change, PSI %.2f%n",
                    seed, psi.trippedAfter() - change(t), psi.lastPsi());
            assertThat(psi.trippedAfter()).as("seed %s: values seen when the guard tripped (change at %d)", seed, change(t))
                    .isGreaterThan(change(t)).isLessThanOrEqualTo(change(t) + MAX_VALUES_TO_TRIP);
        });
    }

    /** Clean traffic scores exactly as Python did (parity on the training distribution), and never trips the guard. */
    @Test
    void cleanTrafficScoresLikePython() {
        traffic.forEach((seed, t) -> {
            psi.reset();
            for (int i = 0; i < change(t); i++) {
                assertThat(scorer.score(psi.check(t.inputs().get(i))).probability()).as("seed %s, post %d", seed, i)
                        .isCloseTo(t.scores()[i], within(1e-5));
            }
            assertThat(psi.tripped()).as("seed %s: guard tripped on clean traffic (PSI %.3f)", seed, psi.lastPsi())
                    .isFalse();
        });
    }
}
