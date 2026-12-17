package com.engineeringwithspringboot.topk.gateway;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where each service is. */
@ConfigurationProperties("gateway")
public record GatewayProperties(Services services) {

    public record Services(URI ingest, URI topk) {
    }
}
