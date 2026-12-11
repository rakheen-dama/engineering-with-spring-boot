package com.engineeringwithspringboot.cassandra.support;

import com.datastax.oss.driver.api.core.config.DefaultDriverOption;
import org.springframework.boot.cassandra.autoconfigure.DriverConfigLoaderBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class DriverConfig {

    /**
     * Native protocol V4, not the V5 the driver would negotiate with Cassandra 5.0. Under V5, Cassandra adds a
     * 2-byte contention count to every CAS write timeout ({@code ErrorMessage}, for any
     * {@code CasWriteTimeoutException}), and this driver's decoder (native-protocol 1.5.2 {@code WriteTimeout})
     * doesn't read it. {@code FrameCodec} decodes in place, so the 2 bytes are taken for the next frame and the
     * connection is closed ("Unexpected error on channel"), failing every request on it. Episode 6's 50-buyer race
     * times some LWTs out, so it hit this. V4 has no contention count; nothing here needs V5's additions.
     */
    @Bean
    DriverConfigLoaderBuilderCustomizer protocolV4() {
        return builder -> builder.withString(DefaultDriverOption.PROTOCOL_VERSION, "V4");
    }
}
