package com.engineeringwithspringboot.consistenthashing;

import org.springframework.boot.SpringApplication;

public class TestConsistentHashingApplication {

    public static void main(String[] args) {
        SpringApplication.from(ConsistentHashingApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
