package com.engineeringwithspringboot.webhooks.delivery;

import com.engineeringwithspringboot.webhooks.delivery.egress.Egress;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The episodes' options (❌ = broken on purpose) and the knobs they use.
 *
 * @param subscriptions          episode 3: {@code sync-lookup} ❌ | {@code replica}
 * @param pipeline               episode 4: {@code inline} ❌ | {@code staged}
 * @param retry                  episode 5: {@code immediate} ❌ | {@code backoff} ❌ (no jitter) | {@code backoff-jitter}
 * @param breaker                episode 6: {@code none} ❌ | {@code per-endpoint}
 * @param signing                episode 9: {@code body-hmac} ❌ | {@code standard-webhooks}
 * @param egress                 episode 10: {@code registration-check} ❌ | {@code connect-time}
 * @param allowedHosts           hosts exempt from the egress check (the demo's stand-in customer only)
 * @param timeout                connect and response timeout of one attempt
 * @param maxAttempts            attempts before a delivery is dead (dead-letter state; replayable)
 * @param retryBase              first retry delay; doubles per attempt
 * @param retryCap               longest retry delay
 * @param concurrencyPerEndpoint attempts in flight to one endpoint, at most (per instance; {@code staged} only)
 * @param workers                attempts in flight in this instance, at most
 * @param lease                  how long a claimed delivery stays claimed; a worker that dies loses it after this.
 *                               The timeout bounds each read, not the whole attempt: an endpoint that trickles
 *                               its answer can outlast the lease, and the delivery is then sent again
 * @param pollIntervalMs         how often the workers look for due deliveries
 * @param breakerThreshold       consecutive failures that open an endpoint's circuit
 * @param breakerCooldown        how long it stays open before one probe is let through
 * @param subscriptionServiceUrl base URL of subscription-service ({@code sync-lookup} only)
 * @param lookupTimeout          connect and read timeout of that call
 * @param responseBodyLimit      bytes of an endpoint's response kept in the attempt log
 * @param topics                 the topics this service reads
 * @param groups                 its consumer groups
 */
@ConfigurationProperties("delivery")
public record DeliveryProperties(String subscriptions, String pipeline, String retry, String breaker, String signing,
                                 Egress egress, List<String> allowedHosts, Duration timeout, int maxAttempts,
                                 Duration retryBase, Duration retryCap, int concurrencyPerEndpoint, int workers,
                                 Duration lease, long pollIntervalMs, int breakerThreshold, Duration breakerCooldown,
                                 String subscriptionServiceUrl, Duration lookupTimeout, int responseBodyLimit,
                                 Topics topics, Groups groups) {

    public DeliveryProperties {
        egress = egress == null ? Egress.CONNECT_TIME : egress;
    }

    public record Topics(String orders, String subscriptions) {
    }

    public record Groups(String events, String replica) {
    }
}
