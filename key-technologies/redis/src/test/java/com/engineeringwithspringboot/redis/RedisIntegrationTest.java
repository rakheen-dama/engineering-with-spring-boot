package com.engineeringwithspringboot.redis;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context (a standalone Redis and a three-node Redis Cluster) for every test. Each contract
 * starts from {@code FLUSHALL} and {@code CONFIG RESETSTAT}, so the counters it reads are its own.
 * Episodes 4 and 5 kill or promote servers, so they start their own containers.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "ewsb.rate-limit.limit=5",
        "ewsb.rate-limit.window=1s",
        "ewsb.jobs.min-idle=300ms"})
@Import(TestcontainersConfiguration.class)
public @interface RedisIntegrationTest {
}
