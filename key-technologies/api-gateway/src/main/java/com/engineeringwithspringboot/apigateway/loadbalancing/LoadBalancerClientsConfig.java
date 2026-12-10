package com.engineeringwithspringboot.apigateway.loadbalancing;

import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClient;
import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClients;
import org.springframework.context.annotation.Configuration;

/**
 * Two load-balancer clients for the same three inventory instances, one per strategy. Each gets its own
 * child context with its configuration class (deliberately not {@code @Configuration}, so component
 * scanning leaves them out of the main context).
 */
@Configuration(proxyBeanMethods = false)
@LoadBalancerClients({
        @LoadBalancerClient(name = StaticList.SERVICE, configuration = StaticListConfig.class),
        @LoadBalancerClient(name = HealthChecked.SERVICE, configuration = HealthCheckedConfig.class)})
class LoadBalancerClientsConfig {
}
