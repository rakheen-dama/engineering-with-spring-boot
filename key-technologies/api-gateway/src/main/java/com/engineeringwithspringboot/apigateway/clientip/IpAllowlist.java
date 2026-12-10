package com.engineeringwithspringboot.apigateway.clientip;

import java.util.List;
import java.util.function.Function;
import org.springframework.cloud.gateway.server.mvc.handler.GatewayServerResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/** Episode 4: 403 unless the client's address is in one of the allowed networks. */
final class IpAllowlist {

    private IpAllowlist() {
    }

    static HandlerFilterFunction<ServerResponse, ServerResponse> allow(
            List<String> networks, Function<ServerRequest, String> clientIp) {
        var allowed = networks.stream().map(Cidr::parse).toList();
        return (request, next) -> {
            var ip = clientIp.apply(request);
            if (allowed.stream().noneMatch(network -> network.contains(ip))) {
                return GatewayServerResponse.status(HttpStatus.FORBIDDEN).body("not allowed from " + ip);
            }
            return next.handle(request);
        };
    }
}
