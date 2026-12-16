package com.engineeringwithspringboot.digitalwallet.network;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("network")
public record NetworkProperties(URI webhookUrl, String webhookSecret, Duration settleDelay, Duration lostReplyDelay,
                                Duration webhookTimeout, int webhookAttempts, Duration webhookBackoff,
                                Duration webhookMaxBackoff) {
}
