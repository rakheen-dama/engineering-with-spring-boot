package com.engineeringwithspringboot.apigateway.auth;

import java.util.function.BiFunction;
import org.springframework.cloud.gateway.server.mvc.handler.GatewayServerResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/** Episode 3: the gateway checks the bearer token, then tells the backend who the caller is. */
final class BearerToken {

    static final String USER_HEADER = "X-User-Id";

    private BearerToken() {
    }

    /**
     * 401 unless {@code Authorization: Bearer <jwt>} carries a token the decoder accepts (signature,
     * expiry). Otherwise {@code passUser} writes the token's subject onto the request for the backend.
     */
    static HandlerFilterFunction<ServerResponse, ServerResponse> authenticate(
            JwtDecoder decoder, BiFunction<ServerRequest, String, ServerRequest> passUser) {
        return (request, next) -> {
            var authorization = request.headers().firstHeader(HttpHeaders.AUTHORIZATION);
            if (authorization == null || !authorization.startsWith("Bearer ")) return unauthorized("no bearer token");
            String user;
            try {
                user = decoder.decode(authorization.substring("Bearer ".length())).getSubject();
            } catch (JwtException e) {
                return unauthorized(e.getMessage());
            }
            return next.handle(passUser.apply(request, user));
        };
    }

    private static ServerResponse unauthorized(String why) {
        return GatewayServerResponse.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"")
                .body(why);
    }
}
