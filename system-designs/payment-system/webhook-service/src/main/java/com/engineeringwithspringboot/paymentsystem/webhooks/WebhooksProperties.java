package com.engineeringwithspringboot.paymentsystem.webhooks;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param topic        payment-service's intents change stream
 * @param allowedHosts {@code host:port}s that may resolve to private addresses (the merchant stand-in); every other
 *                     endpoint must be public (an endpoint URL is merchant input: no requests into our network)
 */
@ConfigurationProperties("webhooks")
public record WebhooksProperties(String topic, String group, Delivery delivery, List<String> allowedHosts) {

    /** Each attempt's timeout, then retries backing off from {@code backoff} up to {@code maxBackoff}, jittered. */
    public record Delivery(Duration timeout, Duration backoff, Duration maxBackoff, int maxAttempts, Duration interval) {
    }
}
