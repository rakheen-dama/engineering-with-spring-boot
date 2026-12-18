package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param topics     payment-service's change stream
 * @param payments   payment-service, asked to settle a charge
 * @param network    the card network: inquiries, reversals, settlement files
 */
@ConfigurationProperties("reconciliation")
public record ReconciliationProperties(Topics topics, Service payments, Service network, Inquiry inquiry,
                                       Settlement settlement) {

    public record Topics(String intents, String transactions) {
    }

    public record Service(URI url, String token, Duration connectTimeout, Duration timeout) {
    }

    /** The first question after {@code delay}, then {@code backoff}, doubling; {@code maxAttempts} in all. */
    public record Inquiry(Duration delay, Duration backoff, int maxAttempts, Duration pollInterval, Duration lease) {
    }

    /** @param margin a payment younger than this at a file's cutoff is left for the next file */
    public record Settlement(Duration margin, boolean scheduled, String cron) {
    }
}
