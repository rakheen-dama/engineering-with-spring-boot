package com.engineeringwithspringboot.temporal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class TemporalApplication {

    public static void main(String[] args) {
        SpringApplication.run(TemporalApplication.class, args);
    }
}
