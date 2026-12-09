package com.engineeringwithspringboot.kafka;

import com.engineeringwithspringboot.kafka.commits.Crashes;
import com.engineeringwithspringboot.kafka.exactlyonce.ProcessorCrashes;
import com.engineeringwithspringboot.kafka.poison.Outages;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.lang.annotation.*;

/**
 * One shared context for every test: a three-node Kafka cluster and Postgres. Episode 9's clock is
 * compressed from days to seconds, so retention and compaction run while the test watches. The test-only
 * fault hooks ({@link Crashes}, {@link Outages}, {@link ProcessorCrashes}) are in every test's context, so all tests share one
 * context (and one cluster); they do nothing until a test arms them.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {"parcels.status.retention=3s", "parcels.status.segment=1s"})
@Import({TestcontainersConfiguration.class, Crashes.class, Outages.class, ProcessorCrashes.class})
public @interface KafkaIntegrationTest {
}
