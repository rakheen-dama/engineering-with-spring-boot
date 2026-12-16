package com.engineeringwithspringboot.newsaggregator.gateway;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where each service is. */
@ConfigurationProperties("gateway")
public record GatewayProperties(Services services) {

    public record Services(URI feed, URI ingestion, URI media) {
    }
}
