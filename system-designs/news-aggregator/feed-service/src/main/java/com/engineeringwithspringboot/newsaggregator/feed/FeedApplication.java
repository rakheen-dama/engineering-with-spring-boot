package com.engineeringwithspringboot.newsaggregator.feed;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * The reader-facing side: keeps its own copy of every article (from {@code news.articles} and
 * {@code news.thumbnails}), precomputes each region's feed in Redis, and serves {@code GET /feed}. Read-heavy and
 * stateless, so it scales out on its own (episode 8).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class FeedApplication {

    /** The config file's name ({@code feed-service.yaml}): the services share one classpath in the system tests. */
    public static final String CONFIG_NAME = "feed-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(FeedApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
