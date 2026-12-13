package com.engineeringwithspringboot.ml.featureengineering.skew;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.engineeringwithspringboot.ml.featureengineering.support.Golden;
import org.junit.jupiter.api.Test;

class SharedSpecTest extends ParityContract {

    @Override
    String features() {
        return "shared-spec";
    }

    /** Below the score: the online store's inputs are the numbers Python computed from the same log. */
    @Test
    void storeInputsMatchTheOfflineInputs() throws Exception {
        for (Golden.Case c : Golden.load().cases()) {
            Golden.replay(c, store, redis);
            var online = store.read(c.post(), c.at());
            c.inputs().forEach((name, expected) -> assertThat(online.get(name))
                    .as("%s of %s", name, c.post())
                    .isCloseTo(expected, within(1e-9 * Math.max(1, Math.abs(expected)))));
        }
    }
}
