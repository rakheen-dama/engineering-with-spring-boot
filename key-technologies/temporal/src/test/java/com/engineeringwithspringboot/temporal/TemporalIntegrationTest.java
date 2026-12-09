package com.engineeringwithspringboot.temporal;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context, one Temporal cluster and one set of workers for every test. Test-only
 * fault seams (hooks that hold or stall an activity) are beans in {@link TestHooks}, so they are
 * part of that one context.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestHooks.class})
public @interface TemporalIntegrationTest {
}
