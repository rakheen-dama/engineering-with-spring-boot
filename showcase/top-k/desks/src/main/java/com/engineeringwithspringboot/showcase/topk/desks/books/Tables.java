package com.engineeringwithspringboot.showcase.topk.desks.books;

import org.flywaydb.core.Flyway;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The service starts whether or not its database is there. The tables are made as soon as it is ({@link #ready()}). */
@Configuration(proxyBeanMethods = false)
public class Tables {

    private final Flyway flyway;
    private boolean ready;

    Tables(Flyway flyway) {
        this.flyway = flyway;
    }

    @Bean
    static FlywayMigrationStrategy notAtTheStart() {
        return flyway -> { };
    }

    /** Fails like any other question while the database is away. */
    public synchronized void ready() {
        if (!ready) {
            flyway.migrate();
            ready = true;
        }
    }
}
