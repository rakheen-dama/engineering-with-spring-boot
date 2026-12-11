package com.engineeringwithspringboot.scalingreads;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestSupport.class})
public @interface ScalingReadsIntegrationTest {
}
