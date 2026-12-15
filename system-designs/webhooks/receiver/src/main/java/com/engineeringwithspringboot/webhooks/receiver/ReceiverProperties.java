package com.engineeringwithspringboot.webhooks.receiver;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param dedupe       episode 7: {@code none} ❌ | {@code webhook-id}
 * @param dedupeWindow how long a processed webhook-id is remembered
 * @param apply        episode 8: {@code arrival-order} ❌ | {@code version-check}
 * @param tolerance    how old a {@code webhook-timestamp} may be (Standard Webhooks; replay protection, episode 9)
 */
@ConfigurationProperties("receiver")
public record ReceiverProperties(String dedupe, Duration dedupeWindow, String apply, Duration tolerance) {
}
