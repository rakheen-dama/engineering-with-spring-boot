package com.engineeringwithspringboot.elasticsearch;

import com.engineeringwithspringboot.elasticsearch.sync.Faults;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.lang.annotation.*;

/**
 * One shared context (Elasticsearch + Postgres) for every test. The outbox relay is driven by the tests;
 * {@link Faults} lets episode 9 crash or pause a write on its way to Elasticsearch.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = "bookstore.sync.relay-enabled=false")
@Import({TestcontainersConfiguration.class, Faults.class})
public @interface ElasticsearchIntegrationTest {
}
