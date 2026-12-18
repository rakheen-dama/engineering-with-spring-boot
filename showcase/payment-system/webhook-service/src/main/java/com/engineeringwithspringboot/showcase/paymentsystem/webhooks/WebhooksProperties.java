package com.engineeringwithspringboot.showcase.paymentsystem.webhooks;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param topic        payment-service's change stream of payment intents
 * @param secretsKey   AES key in hex (16 or 32 bytes): endpoints' secrets are stored encrypted with it
 * @param allowedHosts hosts exempt from the address check (the demo shop, on this project's network; none in production)
 * @param timeout      the deadline of one whole attempt, after the name is resolved ({@code dnsTimeout})
 * @param retryBase    ceiling of the first retry delay; doubles per failed attempt, up to {@code retryCap}
 * @param lease        how long a claimed delivery stays claimed; longer than any attempt can take
 * @param workers      attempts in flight in this instance, at most
 * @param retention    how long finished deliveries are kept
 */
@ConfigurationProperties("webhooks")
public record WebhooksProperties(String topic, String secretsKey, List<String> allowedHosts, int maxEndpoints,
                                 Duration connectTimeout, Duration timeout, Duration dnsTimeout, int maxAttempts,
                                 Duration retryBase, Duration retryCap, Duration lease, Duration pollInterval,
                                 int workers, Duration retention) {
}
