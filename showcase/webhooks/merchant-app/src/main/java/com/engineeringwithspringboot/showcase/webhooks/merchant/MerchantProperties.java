package com.engineeringwithspringboot.showcase.webhooks.merchant;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param dedupeWindow     how long a processed webhook-id is remembered (longer than the platform retries)
 * @param tolerance        how old a {@code webhook-timestamp} may be (Standard Webhooks' replay window)
 * @param holdTimeout      how long a held request waits for Release before it carries on
 * @param receivedRetention how long the log of received requests is kept
 * @param publicBaseUrl    where the platform reaches this server (the hooks are under {@code /hooks/})
 */
@ConfigurationProperties("merchant")
public record MerchantProperties(Duration dedupeWindow, Duration tolerance, Duration holdTimeout,
                                 Duration receivedRetention, String publicBaseUrl) {
}
