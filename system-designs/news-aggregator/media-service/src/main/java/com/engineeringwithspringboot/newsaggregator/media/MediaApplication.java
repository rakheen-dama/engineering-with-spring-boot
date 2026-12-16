package com.engineeringwithspringboot.newsaggregator.media;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Thumbnails: fetches each article's image from the publisher, makes three sizes, stores them in object storage
 * (served through the edge cache) and announces them on {@code news.thumbnails}. CPU-heavy, and it waits on
 * publishers' image hosts, which can be slow or down: kept apart so that none of that delays an article (episode 7).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class MediaApplication {

    /** The config file's name ({@code media-service.yaml}): the services share one classpath in the system tests. */
    public static final String CONFIG_NAME = "media-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(MediaApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
