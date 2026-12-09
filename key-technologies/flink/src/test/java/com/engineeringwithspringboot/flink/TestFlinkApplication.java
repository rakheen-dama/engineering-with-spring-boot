package com.engineeringwithspringboot.flink;

import org.springframework.boot.SpringApplication;

public class TestFlinkApplication {

    public static void main(String[] args) {
        SpringApplication.from(FlinkApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
