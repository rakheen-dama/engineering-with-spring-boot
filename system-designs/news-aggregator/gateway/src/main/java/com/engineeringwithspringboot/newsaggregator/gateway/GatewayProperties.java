package com.engineeringwithspringboot.newsaggregator.gateway;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where each service is, and how long an exchange with one may take ({@link ExchangeDeadline}). */
@ConfigurationProperties("gateway")
public record GatewayProperties(Services services, Duration exchangeTimeout) {

    public record Services(URI feed, URI ingestion, URI media) {
    }
}
