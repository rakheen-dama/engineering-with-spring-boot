package com.engineeringwithspringboot.apigateway;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;

/**
 * One shared context: the gateway on a random port, with its stand-in backends on free ports.
 * Contracts send real HTTP to the gateway ({@link GatewayClient}) and read what each backend received.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "ewsb.backends.free-ports=true",
        "ewsb.rate-limit.capacity=5",
        "ewsb.rate-limit.period=1h",
        "spring.cloud.loadbalancer.health-check.interval=200ms"})
@Import(TestcontainersConfiguration.class)
public @interface ApiGatewayIntegrationTest {
}
