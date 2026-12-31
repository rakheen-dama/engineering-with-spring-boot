package com.engineeringwithspringboot.showcase.topk.loaningest;

import java.security.Security;
import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Takes loans in. What it has answered with 202 is in Kafka and will be counted, also while nobody counts.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class LoanIngestApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "loan-ingest";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        // And one that did: what comes back at another address (a restarted container) is found there after 1 s, not Java's 30.
        Security.setProperty("networkaddress.cache.ttl", "1");
        new SpringApplicationBuilder(LoanIngestApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }

    /** Tests hand in one that they move. */
    @Bean
    @ConditionalOnMissingBean
    InstantSource clock() {
        return InstantSource.system();
    }
}
