package com.engineeringwithspringboot.apidesign;

import org.springframework.boot.SpringApplication;

public class TestApiDesignApplication {

    public static void main(String[] args) {
        SpringApplication.from(ApiDesignApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
