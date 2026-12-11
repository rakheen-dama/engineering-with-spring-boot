package com.engineeringwithspringboot.dynamodb;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DynamoDbApplication {

    public static void main(String[] args) {
        SpringApplication.run(DynamoDbApplication.class, args);
    }
}
