package com.engineeringwithspringboot.scalingreads;

import org.springframework.boot.SpringApplication;

public class TestScalingReadsApplication {

    public static void main(String[] args) {
        SpringApplication.from(ScalingReadsApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
