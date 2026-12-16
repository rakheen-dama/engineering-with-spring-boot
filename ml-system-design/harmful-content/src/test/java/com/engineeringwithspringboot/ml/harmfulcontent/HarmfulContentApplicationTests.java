package com.engineeringwithspringboot.ml.harmfulcontent;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureParams;
import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureSpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@HarmfulContentTest
class HarmfulContentApplicationTests {

    @Autowired FeatureSpec spec;
    @Autowired FeatureParams params;

    @Test
    void loadsTheArtifactsTrainExported() {
        assertThat(spec.columns()).isEqualTo(params.columns().size());
        assertThat(params.thresholds().sequence()).isGreaterThan(params.thresholds().perScore());
    }
}
