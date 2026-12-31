package com.engineeringwithspringboot.showcase.topk.desks;

import java.security.Security;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Not part of Dueslip: the libraries around it, which lend books, hand the loans in through the front door, and keep their own
 * books of what they lent.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class DesksApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "desks";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        // And one that did: what comes back at another address (a restarted container) is found there after 1 s, not Java's 30.
        Security.setProperty("networkaddress.cache.ttl", "1");
        new SpringApplicationBuilder(DesksApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
}
