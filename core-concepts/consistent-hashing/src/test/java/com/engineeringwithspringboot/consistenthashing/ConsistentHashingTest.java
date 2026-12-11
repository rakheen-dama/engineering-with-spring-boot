package com.engineeringwithspringboot.consistenthashing;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * One shared context and six cache nodes for every test. Each contract starts from {@code FLUSHALL} and
 * {@code CONFIG RESETSTAT}, so the counts it reads are its own.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.docker.compose.enabled=false", "ewsb.command-timeout=1s"})
@Import(TestcontainersConfiguration.class)
public @interface ConsistentHashingTest {
}
