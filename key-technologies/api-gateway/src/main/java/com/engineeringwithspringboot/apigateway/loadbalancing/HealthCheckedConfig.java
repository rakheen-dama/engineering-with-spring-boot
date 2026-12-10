package com.engineeringwithspringboot.apigateway.loadbalancing;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestClient;

/**
 * ✅ Episode 7: the same list, filtered by health checks. Every
 * {@code spring.cloud.loadbalancer.health-check.interval} the load balancer calls each instance's
 * {@code /health} and round-robins over those that answered 200.
 */
class HealthCheckedConfig {

    @Bean
    ServiceInstanceListSupplier instances(Backends backends, ConfigurableApplicationContext context) {
        return ServiceInstanceListSupplier.builder()
                .withBase(Inventory.fixedList(HealthChecked.SERVICE, backends))
                .withBlockingHealthChecks(RestClient.create())
                .build(context);
    }
}
