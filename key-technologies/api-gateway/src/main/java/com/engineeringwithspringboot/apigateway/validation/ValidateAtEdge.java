package com.engineeringwithspringboot.apigateway.validation;

import static com.engineeringwithspringboot.apigateway.validation.EdgeChecks.bodyAtMost;
import static com.engineeringwithspringboot.apigateway.validation.EdgeChecks.knownApiKey;
import static com.engineeringwithspringboot.apigateway.validation.EdgeChecks.wellFormedOrder;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.adaptCachedBody;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.requestSize;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ✅ Episode 2. Cheapest check first: the body's declared size (413), then the API key (401), then the
 * body's real size (413: a chunked request declares no size), then its shape (400). Only a request that passes all three reaches the orders service.
 */
@Component("validate-at-edge")
class ValidateAtEdge implements GatewayStrategy {

    private final Backends backends;
    private final EdgeProperties edge;

    ValidateAtEdge(Backends backends, EdgeProperties edge) {
        this.backends = backends;
        this.edge = edge;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("validate-at-edge.orders")
                .POST("/orders", http())
                .before(uri(backends.uri("orders")))
                .before(requestSize(edge.maxBody()))     // declared Content-Length over the limit: 413
                .filter(knownApiKey(edge.apiKeys()))     // 401
                .filter(bodyAtMost(edge.maxBody()))      // the bytes actually sent over the limit: 413
                .filter(wellFormedOrder())               // 400
                .before(adaptCachedBody())               // forward the body wellFormedOrder() read
                .build();
    }
}
