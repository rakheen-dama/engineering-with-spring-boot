package com.engineeringwithspringboot.showcase.contention.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Frontrow: a ticketing site. Every hold, limit and sale lives in one Postgres database, so any number of instances
 * can run side by side; nothing is kept in memory.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class FrontrowApplication {

    public static void main(String[] args) {
        SpringApplication.run(FrontrowApplication.class, args);
    }
}
