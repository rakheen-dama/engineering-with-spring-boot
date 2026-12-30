package com.engineeringwithspringboot.uber.city;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/** The world around the system: drivers and their phones, the push provider, the maps API. */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class CityApplication {

    public static final String CONFIG_NAME = "city";

    public static void main(String[] args) {
        new SpringApplicationBuilder(CityApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
