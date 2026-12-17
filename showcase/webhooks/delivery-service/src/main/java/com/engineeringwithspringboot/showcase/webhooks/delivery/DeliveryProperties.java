package com.engineeringwithspringboot.showcase.webhooks.delivery;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param egressAllowedHosts     hosts exempt from the egress check: only the demo merchant, on the platform's own
 *                               network in this demo. A real deployment has none
 * @param timeout                connect and response timeout of one attempt
 * @param maxAttempts            attempts before a delivery is dead (dead letter; replayable)
 * @param retryBase              ceiling of the first retry delay; doubles per failed attempt (full jitter below it)
 * @param retryCap               longest retry delay
 * @param concurrencyPerEndpoint attempts in flight to one endpoint, at most (per instance)
 * @param workers                attempts in flight in this instance, at most
 * @param lease                  how long a claimed delivery stays claimed; a worker that dies loses it after this.
 *                               The timeout bounds each read, not the whole attempt: an endpoint that trickles its
 *                               answer can outlast the lease, and the delivery is then sent again
 * @param pollIntervalMs         how often the workers look for due deliveries
 * @param breakerThreshold       consecutive failures that open an endpoint's circuit
 * @param breakerCooldown        how long it stays open before one probe is let through
 * @param responseBodyLimit      bytes of an endpoint's response kept in the attempt log
 * @param retention              how long finished deliveries, their attempts and their events are kept
 * @param shutdownGrace          on shutdown, how long attempts in flight may take to finish (the rest come back by
 *                               their lease)
 * @param topics                 the topics this service reads
 * @param groups                 its consumer groups
 */
@ConfigurationProperties("delivery")
public record DeliveryProperties(List<String> egressAllowedHosts, Duration timeout, int maxAttempts,
                                 Duration retryBase, Duration retryCap, int concurrencyPerEndpoint, int workers,
                                 Duration lease, long pollIntervalMs, int breakerThreshold, Duration breakerCooldown,
                                 int responseBodyLimit, Duration retention, Duration shutdownGrace, Topics topics,
                                 Groups groups) {

    public record Topics(String orders, String subscriptions) {
    }

    public record Groups(String events, String replica) {
    }
}
