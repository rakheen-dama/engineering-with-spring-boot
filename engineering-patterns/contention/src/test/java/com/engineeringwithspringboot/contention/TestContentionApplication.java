package com.engineeringwithspringboot.contention;

import org.springframework.boot.SpringApplication;

/**
 * Run the app against a throwaway Testcontainers Postgres instead of compose.yaml:
 * {@code ./gradlew :engineering-patterns:contention:bootTestRun}
 */
public class TestContentionApplication {

    public static void main(String[] args) {
        // Testcontainers provides Postgres here, so don't also start compose.yaml.
        System.setProperty("spring.docker.compose.enabled", "false");
        SpringApplication.from(ContentionApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
