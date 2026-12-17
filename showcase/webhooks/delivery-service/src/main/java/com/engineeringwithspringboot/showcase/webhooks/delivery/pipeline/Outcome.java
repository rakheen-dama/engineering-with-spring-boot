package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import java.time.Duration;
import java.time.Instant;

/**
 * What one attempt got back. {@code statusCode} is null when there was no response (timeout, refused, blocked).
 * Success is a 2xx and nothing else: a 3xx is a failure (redirects are not followed), and so is a 4xx.
 */
public record Outcome(Instant startedAt, long durationMs, Integer statusCode, String error, String responseBody,
                      Duration retryAfter) {

    public boolean succeeded() {
        return statusCode != null && statusCode / 100 == 2;
    }

    /** 410 Gone: the receiver asks us to stop (Standard Webhooks: disable the endpoint). */
    public boolean gone() {
        return statusCode != null && statusCode == 410;
    }
}
