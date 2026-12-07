package com.engineeringwithspringboot.longrunningtasks;

import org.springframework.boot.SpringApplication;

/**
 * Run the app against throwaway Testcontainers instead of compose.yaml:
 * {@code ./gradlew :engineering-patterns:long-running-tasks:bootTestRun}
 */
public class TestLongRunningTasksApplication {

    public static void main(String[] args) {
        System.setProperty("spring.docker.compose.enabled", "false");
        SpringApplication.from(LongRunningTasksApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
