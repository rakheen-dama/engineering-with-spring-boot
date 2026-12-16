package com.engineeringwithspringboot.ml.harmfulcontent.parity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.ml.harmfulcontent.HarmfulContentTest;
import com.engineeringwithspringboot.ml.harmfulcontent.serving.Moderation;
import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore;
import com.engineeringwithspringboot.ml.harmfulcontent.support.Golden;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Training/serving parity (the skeleton every episode stands on; feature-engineering's episode 6 is the full story).
 * Python exported 200 cases: a post at a moment of its life and what the offline code computed from it. Each case is
 * written into an empty online store the way production writes arrive, and the served path recomputes it: the spec's
 * columns, the encoder's embedding, the head's harm logit, the light model's score.
 */
@HarmfulContentTest
class ParityTest {

    static final double TOLERANCE = 1e-4;

    @Autowired OnlineStore store;
    @Autowired Moderation moderation;
    @Autowired RedisCommands<String, String> redis;

    @Test
    void theServedPathComputesWhatPythonComputed() throws Exception {
        double worst = 0;
        for (Golden.Case c : Golden.load().cases()) {
            redis.flushall();
            store.registerCreator(c.creator());
            store.uploadPost(c.post(), c.creator().id(), c.uploadedAt(), c.text(), c.image(), false);
            store.addActivity(c.post(), store.counters(c.post()), c.views(), c.reports(), c.negatives(), false);

            Moderation.Explanation e = moderation.explain(c.post(), c.at());
            for (int i = 0; i < c.columns().length; i++) {
                assertThat(e.columns()[i]).as("%s column %d", c.post(), i).isCloseTo(c.columns()[i], within(1e-5f));
            }
            for (int i = 0; i < c.embedding().length; i++) {
                assertThat(e.embedding()[i]).as("%s embedding %d", c.post(), i).isCloseTo(c.embedding()[i], within(1e-5f));
            }
            assertThat(e.harmLogit()).as("%s harm logit", c.post()).isCloseTo(c.harmLogit(), within(TOLERANCE));
            assertThat(e.lightScore()).as("%s light score", c.post()).isCloseTo(c.lightScore(), within(TOLERANCE));
            worst = Math.max(worst, Math.max(Math.abs(e.harmLogit() - c.harmLogit()), Math.abs(e.lightScore() - c.lightScore())));
        }
        System.out.printf("parity: 200 cases, worst |Java - Python| over harm logit and light score %.2e%n", worst);
    }
}
