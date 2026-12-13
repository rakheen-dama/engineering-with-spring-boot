package com.engineeringwithspringboot.ml.featureengineering.coldstart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.ml.featureengineering.FeatureEngineeringTest;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureParams;
import com.engineeringwithspringboot.ml.featureengineering.serving.Scorer;
import com.engineeringwithspringboot.ml.featureengineering.store.OnlineStore;
import com.engineeringwithspringboot.ml.featureengineering.support.Golden;
import io.lettuce.core.api.sync.RedisCommands;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7, the serving side: a creator with no decided post yet has no removal rate. The store has no
 * {@code decided} field for them; the online path must serve that as missing (indicator 1, value 0) as training
 * did, not as a rate of 0.
 */
@FeatureEngineeringTest
class ColdStartServingTest {

    @Autowired OnlineStore store;
    @Autowired Scorer scorer;
    @Autowired FeatureParams params;
    @Autowired RedisCommands<String, String> redis;

    @Test
    void aNewcomerIsServedAsMissingLikeInTraining() throws Exception {
        int value = params.columns().indexOf("creator_removal_rate");
        int missing = params.columns().indexOf("creator_removal_rate_missing");
        var cold = Golden.load().cases().stream().filter(c -> c.inputs().get("creator_decided") == 0).toList();
        assertThat(cold).hasSizeGreaterThanOrEqualTo(40);
        for (Golden.Case c : cold) {
            Golden.replay(c, store, redis);
            Scorer.Score s = scorer.score(c.post(), c.at(), "streaming", "unguarded");
            assertThat(s.columns()[missing]).as("missing indicator of %s", c.post()).isEqualTo(1f);
            assertThat(s.columns()[value]).as("removal rate of %s", c.post()).isEqualTo(0f);
            assertThat(s.probability()).as("score of %s", c.post()).isCloseTo(c.score(), within(1e-5));
        }
    }
}
