package com.engineeringwithspringboot.showcase.paymentsystem.webhooks;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param topic        payment-service's change stream of payment intents
 * @param secretsKey   AES key in hex (16 or 32 bytes): endpoints' secrets are stored encrypted with it
 * @param allowedHosts {@code host:port}s exempt from the address check (the demo shop, on this project's network; none in production)
 * @param timeout      the deadline of one whole attempt, from the name's lookup to the end of the answer
 * @param retryBase    ceiling of the first retry delay; doubles per failed attempt, up to {@code retryCap}
 * @param lease        how long a claimed delivery stays claimed; longer than any attempt can take
 * @param workers      attempts in flight in this instance, at most
 * @param maxPerEndpoint of those, to one endpoint (per instance): times {@code maxEndpoints}, less than {@code workers},
 *                     so one merchant's slow shops never hold up everybody
 * @param retention    how long finished deliveries are kept; longer than the topic keeps changes (7 days)
 */
@ConfigurationProperties("webhooks")
public record WebhooksProperties(String topic, String secretsKey, List<String> allowedHosts, int maxEndpoints,
                                 Duration connectTimeout, Duration timeout, Duration dnsTimeout, int maxAttempts,
                                 Duration retryBase, Duration retryCap, Duration lease, Duration pollInterval,
                                 int workers, int maxPerEndpoint, Duration retention) {

    private static final Duration CHANGES_KEPT = Duration.ofDays(7);   // contracts/events.md, "The change stream"

    public WebhooksProperties {
        if (lease.compareTo(timeout.multipliedBy(2)) < 0) {
            throw new IllegalArgumentException("webhooks.lease must be at least twice webhooks.timeout: a live attempt "
                    + "has to be recorded before its lease runs out");
        }
        if (retention.compareTo(CHANGES_KEPT) <= 0) {
            throw new IllegalArgumentException("webhooks.retention must be longer than the 7 days the topic keeps "
                    + "changes: a change read again after its delivery was deleted would be sent again");
        }
    }
}
