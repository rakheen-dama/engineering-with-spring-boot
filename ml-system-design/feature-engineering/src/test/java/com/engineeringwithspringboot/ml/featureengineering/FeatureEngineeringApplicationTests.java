package com.engineeringwithspringboot.ml.featureengineering;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.featureengineering.model.FeatureParams;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureSpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@FeatureEngineeringTest
class FeatureEngineeringApplicationTests {

    @Autowired FeatureSpec spec;
    @Autowired FeatureParams params;

    @Test
    void loadsTheArtifactsTrainExported() {
        assertThat(spec.features()).hasSize(9);
        assertThat(params.columns()).hasSize(16).startsWith("followers", "account_age");
        assertThat(params.threshold()).isBetween(0.0, 1.0);
    }
}
