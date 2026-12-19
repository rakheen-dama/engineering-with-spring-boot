package com.engineeringwithspringboot.newsfeed.feed;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * Owns the feeds. Two roles in one codebase, because both work on the same tables ({@code feed.roles}): {@code api}
 * answers GET /feed, {@code worker} takes new posts and follows off the queues and writes them into feeds. compose.yaml
 * runs a container of each, so a burst of posts doesn't take the readers' CPU.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class FeedApplication {

    /** The config file's name ({@code feed-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "feed-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(FeedApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
