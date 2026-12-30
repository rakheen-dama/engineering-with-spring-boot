package com.engineeringwithspringboot.jobscheduler.gateway;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where schedule-service's API is (no client ever calls the workers), and how many requests may be on their way to it
 * at the same time ({@link InFlight}).
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Services services, int inFlight) {

    public record Services(URI schedule) {
    }
}
