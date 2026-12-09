package com.engineeringwithspringboot.timescaledb;

import org.springframework.boot.SpringApplication;

public class TestTimescaledbApplication {

    public static void main(String[] args) {
        SpringApplication.from(TimescaledbApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
