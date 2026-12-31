package com.engineeringwithspringboot.showcase.uber.location;

import java.security.Security;
import java.time.InstantSource;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Where every driver is now, on three Redis servers. Nothing here is the record of anything: a position that got lost is back
 * with the next ping.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class LocationApplication {

    /** The config file's name: the services share a classpath in the end-to-end test. */
    public static final String CONFIG_NAME = "location-service";

    public static void main(String[] args) {
        // A name that didn't resolve (a container restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        // And one that did: what comes back at another address (a restarted container) is found there after 1 s, not Java's 30.
        Security.setProperty("networkaddress.cache.ttl", "1");
        new SpringApplicationBuilder(LocationApplication.class)
                .properties("spring.config.name=" + CONFIG_NAME)
                .run(args);
    }
    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }
}
