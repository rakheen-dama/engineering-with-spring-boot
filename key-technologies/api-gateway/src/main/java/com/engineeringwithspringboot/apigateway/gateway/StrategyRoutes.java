package com.engineeringwithspringboot.apigateway.gateway;

import static org.springframework.web.servlet.function.RequestPredicates.param;

import java.util.Map;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Puts every strategy's route table behind {@code ?strategy=<bean name>}, so all of them run side by side
 * in one gateway. The query parameter goes on to the backend too; the stand-ins ignore it.
 */
@Configuration(proxyBeanMethods = false)
class StrategyRoutes {

    /**
     * The id of the route that handled a request, as the gateway recorded it. Contracts read it. A response
     * a filter built with a plain {@code ServerResponse} (Spring Cloud Gateway's own 429, for one) has
     * read-only headers and goes out without it; this module's filters use {@code GatewayServerResponse}.
     */
    public static final String ROUTE_HEADER = "X-Gateway-Route";

    @Bean
    RouterFunction<ServerResponse> gatewayStrategies(Map<String, GatewayStrategy> strategies) {
        RouterFunction<ServerResponse> all = null;
        for (var strategy : strategies.entrySet()) {
            var routes = RouterFunctions.nest(param("strategy", strategy.getKey()), strategy.getValue().routes());
            all = all == null ? routes : all.and(routes);
        }
        return all.filter(reportRoute());
    }

    private static HandlerFilterFunction<ServerResponse, ServerResponse> reportRoute() {
        return (request, next) -> {
            var response = next.handle(request);
            String routeId = MvcUtils.getAttribute(request, MvcUtils.GATEWAY_ROUTE_ID_ATTR);
            if (routeId == null) return response;
            try {
                response.headers().set(ROUTE_HEADER, routeId);
            } catch (UnsupportedOperationException readOnlyHeaders) {
                // leave the response as the filter built it
            }
            return response;
        };
    }
}
