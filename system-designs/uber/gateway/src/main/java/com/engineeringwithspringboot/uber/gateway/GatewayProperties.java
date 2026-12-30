package com.engineeringwithspringboot.uber.gateway;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where each service is (matching-service isn't here: no client ever calls it), and how many requests may be on their
 * way to one of them at the same time ({@link InFlight}).
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Services services, int inFlight) {

    public record Services(URI ride, URI location) {
    }
}
