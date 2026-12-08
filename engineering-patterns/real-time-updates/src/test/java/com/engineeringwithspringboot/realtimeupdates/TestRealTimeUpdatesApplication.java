package com.engineeringwithspringboot.realtimeupdates;

import org.springframework.boot.SpringApplication;

/**
 * Run the app against throwaway Testcontainers instead of compose.yaml:
 * {@code ./gradlew :engineering-patterns:real-time-updates:bootTestRun}
 */
public class TestRealTimeUpdatesApplication {

    public static void main(String[] args) {
        System.setProperty("spring.docker.compose.enabled", "false");
        SpringApplication.from(RealTimeUpdatesApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
