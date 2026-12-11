package com.engineeringwithspringboot.consistenthashing;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ConsistentHashingApplication {

    public static void main(String[] args) {
        SpringApplication.run(ConsistentHashingApplication.class, args);
    }
}
