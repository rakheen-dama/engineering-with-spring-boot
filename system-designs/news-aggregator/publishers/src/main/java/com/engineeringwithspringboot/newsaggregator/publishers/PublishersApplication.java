package com.engineeringwithspringboot.newsaggregator.publishers;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * The outside world, not part of the aggregator: publishers with RSS feeds and images, and a WebSub hub that pushes
 * new items to subscribers. Its state is in memory. It counts what it served (feed requests, 304s, bytes, pushes),
 * which is what a publisher would see of the aggregator's polling (episode 4).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class PublishersApplication {

    public static final String CONFIG_NAME = "publishers";

    public static void main(String[] args) {
        new SpringApplicationBuilder(PublishersApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    /** Wall-clock time; the system tests hand in a clock they move (publication times, lease expiry). */
    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
