package com.engineeringwithspringboot.postgres;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context, and one Postgres, for every test. Flyway creates the schema and {@code DemoData}
 * seeds it once. Episodes 9 and 9b kill or promote servers, so they start their own.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest
@Import(TestcontainersConfiguration.class)
public @interface PostgresIntegrationTest {
}
