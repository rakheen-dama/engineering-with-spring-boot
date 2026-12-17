package com.engineeringwithspringboot.topk.ingest;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * The write firehose's front door: takes view beacons from players and appends them to the {@code views} topic.
 * A stand-in for YouTube's playback logging (the source assumes that topic exists). Stateless: it scales with the
 * view rate, and keeps taking views while counting is behind or down, because Kafka holds them.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class IngestApplication {

    /** The config file's name ({@code view-ingest.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "view-ingest";

    public static void main(String[] args) {
        new SpringApplicationBuilder(IngestApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    /** Wall-clock time; the contracts hand in a clock they move (views happen at simulated times). */
    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
