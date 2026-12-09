package com.engineeringwithspringboot.flink;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context for every test: Kafka and Postgres in Testcontainers, Flink embedded. Checkpoints
 * are only taken when a test asks for one, so each test decides exactly what a restore goes back to.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "ewsb.flink.web-port=0",
        "ewsb.flink.checkpoint-interval=1h",
        "ewsb.flink.state-dir=build/flink-test"})
@Import(TestcontainersConfiguration.class)
public @interface FlinkIntegrationTest {
}
