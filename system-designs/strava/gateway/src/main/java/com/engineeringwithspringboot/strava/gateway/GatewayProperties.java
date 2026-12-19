package com.engineeringwithspringboot.strava.gateway;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where each service is. */
@ConfigurationProperties("gateway")
public record GatewayProperties(Services services) {

    public record Services(URI activity, URI live, URI leaderboard) {
    }
}
