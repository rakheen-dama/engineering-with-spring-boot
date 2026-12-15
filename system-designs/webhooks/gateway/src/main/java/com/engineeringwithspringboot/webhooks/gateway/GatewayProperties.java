package com.engineeringwithspringboot.webhooks.gateway;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where each service is. */
@ConfigurationProperties("gateway")
public record GatewayProperties(Services services) {

    public record Services(URI orders, URI subscriptions, URI delivery) {
    }
}
