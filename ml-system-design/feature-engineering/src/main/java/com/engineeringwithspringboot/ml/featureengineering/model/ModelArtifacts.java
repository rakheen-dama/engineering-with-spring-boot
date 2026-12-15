package com.engineeringwithspringboot.ml.featureengineering.model;

import ai.onnxruntime.OrtException;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

/** What `train` exported to build/ml/main, copied onto the classpath under ml/ by processResources. */
@Configuration(proxyBeanMethods = false)
public class ModelArtifacts {

    @Bean
    FeatureSpec featureSpec() throws IOException {
        return FeatureSpec.load(new ClassPathResource("ml/features.yaml").getInputStream());
    }

    @Bean
    FeatureParams featureParams() throws IOException {
        return FeatureParams.load(new ClassPathResource("ml/feature_params.json").getInputStream());
    }

    @Bean(destroyMethod = "close")
    TakedownModel takedownModel(FeatureParams params) throws IOException, OrtException {
        return new TakedownModel(new ClassPathResource("ml/model.onnx").getContentAsByteArray(), params.columns().size());
    }
}
