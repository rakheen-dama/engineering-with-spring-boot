package com.engineeringwithspringboot.ml.featureengineering;

import org.springframework.boot.SpringApplication;

/** bootRun against a Testcontainers Redis instead of compose.yaml. */
public class TestFeatureEngineeringApplication {

    public static void main(String[] args) {
        SpringApplication.from(FeatureEngineeringApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
