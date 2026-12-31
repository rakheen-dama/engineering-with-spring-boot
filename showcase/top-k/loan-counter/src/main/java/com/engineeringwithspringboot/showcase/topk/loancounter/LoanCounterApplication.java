package com.engineeringwithspringboot.showcase.topk.loancounter;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Counts the loans on four shard databases and publishes the lists of every board and sheet. The only one that can count; it
 * calls no other service, and none calls it.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class LoanCounterApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "loan-counter";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        // And one that did: what comes back at another address (a restarted container) is found there after 1 s, not Java's 30.
        Security.setProperty("networkaddress.cache.ttl", "1");
        new SpringApplicationBuilder(LoanCounterApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
