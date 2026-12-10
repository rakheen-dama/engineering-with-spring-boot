package com.engineeringwithspringboot.apigateway.loadbalancing;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.context.annotation.Bean;

/** ❌ Episode 7: the load balancer round-robins over the fixed list, alive or not. */
class StaticListConfig {

    @Bean
    ServiceInstanceListSupplier instances(Backends backends) {
        return Inventory.fixedList(StaticList.SERVICE, backends);
    }
}
