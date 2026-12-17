package com.engineeringwithspringboot.showcase.webhooks.subscriptions;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param rotationOverlap  how long a rotated-out secret keeps signing next to the new one (24 h; Stripe allows up
 *                         to 7 days)
 * @param egressAllowedHosts hosts exempt from the egress checks: only the demo merchant, which runs on the platform's
 *                         own network in this demo. A real deployment has none.
 * @param handshakeTimeout connect and read timeout of the challenge request
 * @param topic            the endpoint-change topic (compacted)
 * @param createTopics     false where topics are managed outside the app (Strimzi KafkaTopic)
 * @param topicReplicas    the topic's replication factor when this service creates it
 */
@ConfigurationProperties("subscriptions")
public record SubscriptionProperties(Duration rotationOverlap, List<String> egressAllowedHosts,
                                     Duration handshakeTimeout, String topic, boolean createTopics,
                                     short topicReplicas) {
}
