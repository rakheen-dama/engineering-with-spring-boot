package com.engineeringwithspringboot.strava.live;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Follow a friend's run while it happens. Every sharing phone sends its position every few seconds, so this service
 * takes thousands of times more writes than activity-service. And nothing here is the record of anything: it lives in
 * Redis, expires, and may be lost or down without an activity losing a point (episode 9).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class LiveApplication {

    /** The config file's name ({@code live-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "live-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(LiveApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
