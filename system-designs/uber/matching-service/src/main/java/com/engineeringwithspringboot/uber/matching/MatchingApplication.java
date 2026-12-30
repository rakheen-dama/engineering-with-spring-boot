package com.engineeringwithspringboot.uber.matching;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Finds a driver for every ride: ask the nearest one, wait up to ten seconds for a person to answer, ask the next one.
 * It owns no data. What it must not forget, how far each search has got, is in Temporal; what must not be wrong, who
 * is on which ride, is decided by ride-service.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class MatchingApplication {

    /** The config file's name ({@code matching-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "matching-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(MatchingApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
