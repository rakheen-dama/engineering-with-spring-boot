package com.engineeringwithspringboot.topk.reads;

import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * The read side: {@code GET /v1/views/top-k}. Read-heavy, with a tens-of-milliseconds target, so it is its own
 * service: it scales with readers, and (episode 3) keeps answering while counter-service or its databases are down.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class TopKApplication {

    /** The config file's name ({@code topk-service.yaml}): the services share a classpath in the system tests. */
    public static final String CONFIG_NAME = "topk-service";

    public static void main(String[] args) {
        new SpringApplicationBuilder(TopKApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    /** Wall-clock time; the contracts hand in a clock they move (which hour a cache key is for). */
    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
