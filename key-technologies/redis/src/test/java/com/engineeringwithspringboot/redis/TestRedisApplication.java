package com.engineeringwithspringboot.redis;

import org.springframework.boot.SpringApplication;

public class TestRedisApplication {

    public static void main(String[] args) {
        SpringApplication.from(RedisApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
