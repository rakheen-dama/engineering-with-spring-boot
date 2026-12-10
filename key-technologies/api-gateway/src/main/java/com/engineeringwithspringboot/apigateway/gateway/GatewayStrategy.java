package com.engineeringwithspringboot.apigateway.gateway;

import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * One way to configure the gateway: a route table with its filters. Each strategy is a bean named by
 * its {@code ?strategy=} value, and {@link StrategyRoutes} only lets a request into the routes of the
 * strategy it names. Route ids start with the strategy name, so they stay unique.
 */
public interface GatewayStrategy {

    RouterFunction<ServerResponse> routes();
}
