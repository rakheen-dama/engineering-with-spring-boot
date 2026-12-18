package com.engineeringwithspringboot.showcase.scalingreads.app;

import java.security.Security;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Thistlewick: a garden shop's catalogue. What is true is in Postgres; finished product pages are in Redis, where every
 * instance finds them. An instance keeps nothing that another one would miss, so any number can run side by side.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ThistlewickApplication {

    public static void main(String[] args) {
        // A name that didn't resolve (a database restarting) is looked up again after 1 s, not Java's 10.
        Security.setProperty("networkaddress.cache.negative.ttl", "1");
        SpringApplication.run(ThistlewickApplication.class, args);
    }
}
