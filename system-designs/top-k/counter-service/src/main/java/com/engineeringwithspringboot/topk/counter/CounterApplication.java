package com.engineeringwithspringboot.topk.counter;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The write side: consumes {@code views}, keeps the counts (its shard databases, or in episode 10 a sketch in
 * Redis), and publishes every window's top K to {@code topk.snapshots}. The only service that can compute a top K:
 * nobody else reads its databases.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class CounterApplication {

    /** The config file's name ({@code counter-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "counter-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(CounterApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    /** Wall-clock time; the contracts hand in a clock they move (which hour is "the last hour"). */
    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
