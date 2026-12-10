package com.engineeringwithspringboot.apigateway.validation;

import com.engineeringwithspringboot.apigateway.backend.Json;
import java.util.Set;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.cloud.gateway.server.mvc.handler.GatewayServerResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/** Episode 2: checks the gateway can make before a request costs a backend anything. */
final class EdgeChecks {

    private EdgeChecks() {
    }

    /** 401 unless {@code X-Api-Key} is one the gateway knows. */
    static HandlerFilterFunction<ServerResponse, ServerResponse> knownApiKey(Set<String> keys) {
        return (request, next) -> {
            var key = request.headers().firstHeader("X-Api-Key");
            if (key == null || !keys.contains(key)) return reject(HttpStatus.UNAUTHORIZED, "missing or unknown X-Api-Key");
            return next.handle(request);
        };
    }

    /**
     * 400 unless the body is a JSON object with a non-blank {@code sku} and a {@code quantity} from 1 to 100.
     * Reading the body consumes it, so the bytes are cached; {@code adaptCachedBody()} forwards them.
     */
    static HandlerFilterFunction<ServerResponse, ServerResponse> wellFormedOrder() {
        return (request, next) -> {
            var cached = MvcUtils.getOrCacheBody(request);
            var bytes = cached.readAllBytes();
            cached.reset();
            JsonNode order;
            try {
                order = Json.MAPPER.readTree(bytes);
            } catch (JacksonException e) {
                return reject(HttpStatus.BAD_REQUEST, "body is not JSON");
            }
            var sku = order.path("sku");
            var quantity = order.path("quantity");
            if (!sku.isString() || sku.asString().isBlank()) return reject(HttpStatus.BAD_REQUEST, "sku is required");
            if (!quantity.isInt() || quantity.asInt() < 1 || quantity.asInt() > 100) {
                return reject(HttpStatus.BAD_REQUEST, "quantity must be a whole number from 1 to 100");
            }
            return next.handle(request);
        };
    }

    private static ServerResponse reject(HttpStatus status, String detail) {
        return GatewayServerResponse.status(status).body(ProblemDetail.forStatusAndDetail(status, detail));
    }
}
