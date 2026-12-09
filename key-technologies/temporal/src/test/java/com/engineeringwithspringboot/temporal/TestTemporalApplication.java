package com.engineeringwithspringboot.temporal;

import org.springframework.boot.SpringApplication;

public class TestTemporalApplication {

    public static void main(String[] args) {
        SpringApplication.from(TemporalApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
