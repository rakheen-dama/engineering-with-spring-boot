package com.engineeringwithspringboot.apigateway.loadbalancing;

import static org.springframework.cloud.gateway.server.mvc.filter.LoadBalancerFilterFunctions.lb;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;

import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ❌ Episode 7. The gateway spreads requests over the inventory instances, round robin, from a fixed
 * list. When an instance dies, every third request still goes to it and fails.
 */
@Component("static-list")
class StaticList implements GatewayStrategy {

    static final String SERVICE = "inventory-static";

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("static-list.inventory")
                .GET("/inventory/**", http())
                .filter(lb(SERVICE))
                .build();
    }
}
