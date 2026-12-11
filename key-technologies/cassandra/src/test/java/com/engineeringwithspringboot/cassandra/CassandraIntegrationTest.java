package com.engineeringwithspringboot.cassandra;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context and one three-node cluster for every test. Tests never truncate: each writes under fresh
 * partition keys. A test that pauses a node unpauses it and waits until every node sees every node up again.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestClock.Config.class})
public @interface CassandraIntegrationTest {
}
