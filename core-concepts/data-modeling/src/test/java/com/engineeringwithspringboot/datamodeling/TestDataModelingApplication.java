package com.engineeringwithspringboot.datamodeling;

import org.springframework.boot.SpringApplication;

public class TestDataModelingApplication {

    public static void main(String[] args) {
        SpringApplication.from(DataModelingApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
