package com.engineeringwithspringboot.scalingreads;

import com.engineeringwithspringboot.scalingreads.stampede.HeldMissGate;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class TestSupport {

    /** Replaces the app's open cache-miss gate, so a test can hold readers that have just missed the cache. */
    @Bean
    @Primary
    HeldMissGate heldMissGate() {
        return new HeldMissGate();
    }
}
