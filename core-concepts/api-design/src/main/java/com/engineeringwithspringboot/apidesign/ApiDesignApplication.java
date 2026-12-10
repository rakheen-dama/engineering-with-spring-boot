package com.engineeringwithspringboot.apidesign;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ApiDesignApplication {

    public static void main(String[] args) {
        SpringApplication.run(ApiDesignApplication.class, args);
    }
}
