package com.engineeringwithspringboot.newsfeed.follows;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * Owns who follows whom, in both directions, how many followers each account has, and which accounts are celebrities:
 * too many followers to copy a post to (episodes 7 and 7b).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class FollowsApplication {

    /** The config file's name ({@code follow-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "follow-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(FollowsApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
