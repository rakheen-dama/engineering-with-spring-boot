package com.engineeringwithspringboot.cdc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context for every test: Postgres x2, Kafka, Kafka Connect (Debezium), Elasticsearch and Redis.
 * The {@code shop} connector is registered once, at startup. Tests use fresh rows rather than truncating,
 * because the change consumers are always running. Background pollers are off; tests drive them.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = "cdc.schedules-enabled=false")
@Import({TestcontainersConfiguration.class, Faults.class, Pipeline.class})
public @interface CdcIntegrationTest {
}
