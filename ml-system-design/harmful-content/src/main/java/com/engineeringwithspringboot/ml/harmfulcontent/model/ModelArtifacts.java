package com.engineeringwithspringboot.ml.harmfulcontent.model;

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
    ContentEncoder contentEncoder(ModelCalls calls) throws IOException, OrtException {
        return new ContentEncoder(bytes("ml/encoder.onnx"), calls);
    }

    @Bean(destroyMethod = "close")
    HarmHead harmHead() throws IOException, OrtException {
        return new HarmHead(bytes("ml/head.onnx"));
    }

    @Bean(destroyMethod = "close")
    LightModel lightModel() throws IOException, OrtException {
        return new LightModel(bytes("ml/light.onnx"));
    }

    private static byte[] bytes(String path) throws IOException {
        return new ClassPathResource(path).getContentAsByteArray();
    }
}
