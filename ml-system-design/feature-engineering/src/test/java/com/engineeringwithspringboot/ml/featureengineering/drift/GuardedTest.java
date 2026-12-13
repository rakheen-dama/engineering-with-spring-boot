package com.engineeringwithspringboot.ml.featureengineering.drift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.ml.featureengineering.serving.PsiGuard;
import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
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
        serve();
        System.out.printf("guard tripped after %d values (change at %d), PSI %.2f%n", psi.trippedAfter(), change, psi.lastPsi());
        assertThat(psi.trippedAfter()).as("values seen when the guard tripped")
                .isGreaterThan(change).isLessThanOrEqualTo(change + MAX_VALUES_TO_TRIP);
    }

    /** Clean traffic, unguarded or guarded, scores exactly as Python did: parity on the training distribution. */
    @Test
    void cleanTrafficScoresLikePython() {
        for (int i = 0; i < change; i++) {
            RawInputs in = traffic.inputs().get(i);
            assertThat(scorer.score(psi.check(in)).probability()).as("post %d", i)
                    .isCloseTo(traffic.scores()[i], within(1e-5));
        }
        assertThat(psi.tripped()).as("guard tripped on clean traffic (PSI %.3f)", psi.lastPsi()).isFalse();
    }
}
