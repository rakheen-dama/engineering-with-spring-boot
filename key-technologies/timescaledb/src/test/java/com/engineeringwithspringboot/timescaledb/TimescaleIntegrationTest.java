package com.engineeringwithspringboot.timescaledb;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context, and one TimescaleDB, for every test. Each test loads the fixed days it needs, from
 * {@code Fleet.START}. The job scheduler gets no policies here: a policy measures age against the wall clock,
 * so tests call the procedures a policy would call, with fixed times.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = "ewsb.policies.enabled=false")
@Import(TestcontainersConfiguration.class)
public @interface TimescaleIntegrationTest {
}
