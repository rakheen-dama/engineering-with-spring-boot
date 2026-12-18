package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import java.time.Instant;

/** What one attempt came to: the shop's status, or the reason there was none. Only a 2xx is a delivery. */
record Outcome(Instant at, long durationMs, Integer statusCode, String error) {

    boolean delivered() {
        return statusCode != null && statusCode / 100 == 2;
    }

    String failure() {
        return statusCode != null ? String.valueOf(statusCode) : error;
    }
}
