package com.engineeringwithspringboot.multistep;

import org.springframework.boot.SpringApplication;

/** Run the app against Testcontainers instead of compose: ./gradlew :engineering-patterns:multi-step-processes:bootTestRun */
public class TestMultiStepApplication {

    public static void main(String[] args) {
        SpringApplication.from(MultiStepApplication::main)
                .with(TestcontainersConfiguration.class)
                .withAdditionalProfiles("test")
                .run(args);
    }
}
