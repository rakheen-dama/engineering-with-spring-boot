package com.engineeringwithspringboot.apigateway.loadbalancing;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import java.util.List;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import reactor.core.publisher.Flux;

/**
 * Episode 7: the inventory service runs as three instances ({@code inventory-1..3}). This is the list a
 * service registry would hand the gateway, fixed here: no registry runs in this module.
 */
final class Inventory {

    static final List<String> INSTANCES = List.of("inventory-1", "inventory-2", "inventory-3");

    private Inventory() {
    }

    static ServiceInstanceListSupplier fixedList(String serviceId, Backends backends) {
        List<ServiceInstance> instances = INSTANCES.stream()
                .map(name -> (ServiceInstance) new DefaultServiceInstance(name, serviceId,
                        backends.uri(name).getHost(), backends.uri(name).getPort(), false))
                .toList();
        return new ServiceInstanceListSupplier() {
            @Override
            public String getServiceId() {
                return serviceId;
            }

            @Override
            public Flux<List<ServiceInstance>> get() {
                return Flux.just(instances);
            }
        };
    }
}
