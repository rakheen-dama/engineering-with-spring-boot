package com.engineeringwithspringboot.showcase.strava.leaderboard;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Who went furthest, in the world or a country, of all time or lately. A read model: its boards in Redis can always be
 * computed again from its own copy of the activities.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class LeaderboardApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "leaderboard-service";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        new SpringApplicationBuilder(LeaderboardApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
