package com.engineeringwithspringboot.paymentsystem.gateway;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param auth episode 2: {@code api-key} ❌ | {@code signed}
 */
@ConfigurationProperties("gateway")
public record GatewayProperties(Services services, Auth auth, Duration signatureWindow, Credentials credentials,
                                Redis redis) {

    public enum Auth { API_KEY, SIGNED }

    public record Services(URI payments, URI vault, URI reconciliation, URI webhooks) {
    }

    /**
     * Lookups of merchants' keys at payment-service: timeout per call, one retry, and how long an answer is reused
     * (a revoked key keeps working for up to {@code cacheTtl}).
     */
    public record Credentials(Duration timeout, Duration cacheTtl) {
    }

    /** The nonce store: {@code SET NX} under {@code prefix}. */
    public record Redis(String uri, String prefix) {
    }
}
