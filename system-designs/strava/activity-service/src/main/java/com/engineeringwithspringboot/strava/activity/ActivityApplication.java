package com.engineeringwithspringboot.strava.activity;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The durable record: saves activities with their routes, and serves the feed and an activity's page. Few writes
 * (one save per activity, episode 4) and a lot of data (episodes 6 and 7).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ActivityApplication {

    /** The config file's name ({@code activity-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "activity-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(ActivityApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    /** Wall-clock time; the contracts hand in a clock they move (which months are old enough to archive). */
    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
