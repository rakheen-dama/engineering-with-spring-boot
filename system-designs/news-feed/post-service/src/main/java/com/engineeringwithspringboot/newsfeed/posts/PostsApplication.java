package com.engineeringwithspringboot.newsfeed.posts;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * Owns every post: its text, who wrote it and when. Serves them by id (the feed shows ids until the last moment) and by
 * author, and tells feed-service about each new one. It takes the reads of a post that goes viral (episode 10).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class PostsApplication {

    /** The config file's name ({@code post-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "post-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(PostsApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
