package com.engineeringwithspringboot.apigateway.loadbalancing;

import static org.springframework.cloud.gateway.server.mvc.filter.LoadBalancerFilterFunctions.lb;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;

import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ✅ Episode 7. The same round robin over a health-checked list: an instance that stops answering
 * {@code /health} drops out of the rotation at the next check, and comes back when it answers again.
 */
@Component("health-checked")
class HealthChecked implements GatewayStrategy {

    static final String SERVICE = "inventory-checked";

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("health-checked.inventory")
                .GET("/inventory/**", http())
                .filter(lb(SERVICE))
                .build();
    }
}
