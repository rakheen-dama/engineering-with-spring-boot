package com.engineeringwithspringboot.paymentsystem.network;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param lostResponseDelay how long a "lost" response or request keeps the caller waiting: longer than any caller's
 *                          timeout, so the caller gives up first
 * @param holdMax           the longest a held authorization waits for a release
 */
@ConfigurationProperties("network")
public record NetworkProperties(Duration lostResponseDelay, Duration holdMax) {
}
