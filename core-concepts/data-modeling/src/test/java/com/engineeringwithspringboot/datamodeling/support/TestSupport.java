package com.engineeringwithspringboot.datamodeling.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class TestSupport {

    /** Replaces the app's open gate, so a test can hold a write while another request runs. */
    @Bean
    @Primary
    HeldGate heldGate() {
        return new HeldGate();
    }
}
