package com.engineeringwithspringboot.vectordatabases;

import org.springframework.boot.SpringApplication;

public class TestVectorDatabasesApplication {

    public static void main(String[] args) {
        SpringApplication.from(VectorDatabasesApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
