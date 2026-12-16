package com.engineeringwithspringboot.newsaggregator.ingestion;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The data collection side: knows the publishers, discovers their articles (polling their RSS feeds, and WebSub
 * pushes where a publisher has a hub), gives each article one identity, and publishes every new or changed article
 * on {@code news.articles}. Background work, write-heavy, talks to the outside world; nothing here serves readers.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class IngestionApplication {

    /** The config file's name ({@code ingestion-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "ingestion-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(IngestionApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    /** Wall-clock time; episode 4's contract hands in a clock it moves through a simulated day. */
    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
