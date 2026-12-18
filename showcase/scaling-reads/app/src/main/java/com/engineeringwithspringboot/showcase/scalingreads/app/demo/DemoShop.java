package com.engineeringwithspringboot.showcase.scalingreads.app.demo;

import org.flywaydb.core.Flyway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * With {@code DEMO_DATA=true}: 2,000 products and 60,000 reviews, 20,000 of them on product 1. A folder and a history
 * table of its own, so that the shop's own migrations are the same everywhere, with or without it.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("thistlewick.demo-data")
class DemoShop {

    @Bean
    FlywayMigrationStrategy shopThenDemo() {
        return flyway -> {
            flyway.migrate();
            Flyway.configure().configuration(flyway.getConfiguration())
                    .locations("classpath:db/demo").table("flyway_demo_history")
                    .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        };
    }
}
