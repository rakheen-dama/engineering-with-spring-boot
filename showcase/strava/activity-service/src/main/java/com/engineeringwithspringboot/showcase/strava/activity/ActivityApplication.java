package com.engineeringwithspringboot.showcase.strava.activity;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The lasting record: athletes, friendships, saved activities and their routes, on four shard databases. What others need to
 * know of it leaves through an outbox; it calls no other service.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ActivityApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "activity-service";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(ActivityApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
