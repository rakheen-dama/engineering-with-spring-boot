package com.engineeringwithspringboot.dynamodb;

import org.springframework.boot.SpringApplication;

public class TestDynamoDbApplication {

    public static void main(String[] args) {
        SpringApplication.from(DynamoDbApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
