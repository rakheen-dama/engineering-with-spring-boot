package com.engineeringwithspringboot.datamodeling;

import com.engineeringwithspringboot.datamodeling.support.TestSupport;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context and one Postgres for every test, on a random HTTP port. Each test makes its own rows
 * (fresh users, sellers, listings) instead of truncating; only episode 6's shard databases are cleared per test.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.docker.compose.enabled=false")
@Import({TestcontainersConfiguration.class, TestSupport.class})
public @interface DataModelingTest {
}
