package com.engineeringwithspringboot.apidesign;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import com.engineeringwithspringboot.apidesign.support.TestSupport;
import org.springframework.context.annotation.Import;

/**
 * One shared context, one Postgres and one Keycloak for every test, on a random HTTP port and a random gRPC port.
 * Each test makes its own data (a fresh venue, fresh bookings) instead of truncating.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.grpc.server.port=0", "spring.docker.compose.enabled=false"})
@Import({TestcontainersConfiguration.class, TestSupport.class})
public @interface ApiDesignTest {
}
