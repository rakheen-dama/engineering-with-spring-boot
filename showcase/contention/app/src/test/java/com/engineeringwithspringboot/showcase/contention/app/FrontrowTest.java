package com.engineeringwithspringboot.showcase.contention.app;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The whole app against a real Postgres: what is tested here is how the database behaves under contention. One
 * context and one database for every class; each test makes its own events.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "FRONTROW_DB_PASSWORD=unused", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "frontrow.pool-cap=" + FrontrowTest.POOL_CAP, "frontrow.sweep-interval=1h"})
@Import(FrontrowTest.Infra.class)
public @interface FrontrowTest {

    /** Small, so that a rush refills the pool again and again. */
    int POOL_CAP = 25;

    @TestConfiguration(proxyBeanMethods = false)
    class Infra {

        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:18.7-alpine");   // as compose.yaml
        }
    }
}
