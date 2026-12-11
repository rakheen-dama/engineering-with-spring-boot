package com.engineeringwithspringboot.cassandra;

import org.springframework.boot.SpringApplication;

public class TestCassandraApplication {

    public static void main(String[] args) {
        SpringApplication.from(CassandraApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
