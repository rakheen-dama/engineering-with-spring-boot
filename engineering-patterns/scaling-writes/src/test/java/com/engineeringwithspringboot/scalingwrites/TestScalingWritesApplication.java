package com.engineeringwithspringboot.scalingwrites;

import org.springframework.boot.SpringApplication;

/** Runs the app against throwaway Testcontainers instead of compose.yaml. */
public class TestScalingWritesApplication {

    public static void main(String[] args) {
        SpringApplication.from(ScalingWritesApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
