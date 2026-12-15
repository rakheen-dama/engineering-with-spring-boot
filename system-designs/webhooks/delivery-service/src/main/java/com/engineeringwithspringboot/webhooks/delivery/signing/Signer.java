package com.engineeringwithspringboot.webhooks.delivery.signing;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Episode 9: the headers that let a receiver check a webhook came from us. {@code delivery.signing}:
 * {@code body-hmac} ❌ or {@code standard-webhooks}.
 */
public interface Signer {

    /**
     * @param webhookId the event id: the same on every attempt, the receiver's idempotency key
     * @param attemptAt when this attempt is made
     * @param body      exactly the bytes sent
     * @param secrets   the endpoint's signing secrets ({@code whsec_...}), newest first
     */
    Map<String, String> headers(String webhookId, Instant attemptAt, byte[] body, List<String> secrets);
}
