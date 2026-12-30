package com.engineeringwithspringboot.uber.ride;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Fares, rides, offers, and which driver is on which ride: everything that must never be wrong, in one database. A
 * driver can accept an offer while matching-service is down; the answer is decided here.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class RideApplication {

    /** The config file's name ({@code ride-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "ride-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(RideApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
