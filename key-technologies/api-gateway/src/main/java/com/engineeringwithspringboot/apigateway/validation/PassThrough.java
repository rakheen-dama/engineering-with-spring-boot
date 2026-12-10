package com.engineeringwithspringboot.apigateway.validation;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ❌ Episode 2. The gateway only routes. A request with no API key, broken JSON or a huge body still
 * crosses the network and costs the orders service a thread, a parse and a reply.
 */
@Component("pass-through")
class PassThrough implements GatewayStrategy {

    private final Backends backends;

    PassThrough(Backends backends) {
        this.backends = backends;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("pass-through.orders")
                .POST("/orders", http())
                .before(uri(backends.uri("orders")))
                .build();
    }
}
