package com.engineeringwithspringboot.postgres;

import org.springframework.boot.SpringApplication;

public class TestPostgresApplication {

    public static void main(String[] args) {
        SpringApplication.from(PostgresApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
