package com.engineeringwithspringboot.cassandra;

import com.datastax.oss.driver.api.core.config.DefaultDriverOption;
import com.engineeringwithspringboot.cassandra.support.CassandraCluster;
import com.engineeringwithspringboot.cassandra.support.PortMapTranslator;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.boot.cassandra.autoconfigure.DriverConfigLoaderBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/** The same three nodes, image and settings as compose.yaml. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    CassandraCluster cassandraCluster() {
        return new CassandraCluster();
    }

    @Bean
    DynamicPropertyRegistrar cassandraContactPoints(CassandraCluster cluster) {
        return registry -> registry.add("spring.cassandra.contact-points", () -> IntStream.range(0, 3)
                .mapToObj(i -> cluster.host() + ":" + cluster.mappedCqlPort(i))
                .collect(Collectors.joining(",")));
    }

    @Bean
    DriverConfigLoaderBuilderCustomizer portMapTranslator(CassandraCluster cluster) {
        return builder -> {
            var ports = new LinkedHashMap<String, String>();
            for (int i = 0; i < 3; i++) {
                ports.put(Integer.toString(CassandraCluster.cqlPort(i)), cluster.host() + ":" + cluster.mappedCqlPort(i));
            }
            builder.withClass(DefaultDriverOption.ADDRESS_TRANSLATOR_CLASS, PortMapTranslator.class)
                    .withStringMap(PortMapTranslator.PORTS, ports)
                    // Tests pause nodes; after an unpause the driver should be back within a second, not 60 s.
                    .withDuration(DefaultDriverOption.RECONNECTION_BASE_DELAY, Duration.ofMillis(200))
                    .withDuration(DefaultDriverOption.RECONNECTION_MAX_DELAY, Duration.ofSeconds(1));
        };
    }
}
