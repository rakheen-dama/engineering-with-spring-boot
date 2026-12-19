package com.engineeringwithspringboot.strava.leaderboard;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Who ran and rode the furthest, in the world or a country, of all time or lately. A read model of activity-service's
 * events: it keeps its own small copy of every activity, and boards in Redis that can be computed from it again. It
 * can be down, or behind, without stopping anyone from saving a run (episode 10).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class LeaderboardApplication {

    /** The config file's name ({@code leaderboard-service.yaml}): the services share a classpath in the tests. */
    public static final String CONFIG_NAME = "leaderboard-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(LeaderboardApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    /** Wall-clock time; the contracts hand in a clock they move (which days are "the last 7"). */
    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
