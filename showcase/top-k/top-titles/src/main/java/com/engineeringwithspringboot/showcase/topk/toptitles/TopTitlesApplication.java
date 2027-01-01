package com.engineeringwithspringboot.showcase.topk.toptitles;

import java.security.Security;
import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Answers with the newest lists, which it copies from Kafka to Redis. It goes on when counting has stopped.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class TopTitlesApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "top-titles";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        // And one that did: what comes back at another address (a restarted container) is found there after 1 s, not Java's 30.
        Security.setProperty("networkaddress.cache.ttl", "1");
        new SpringApplicationBuilder(TopTitlesApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }
}
