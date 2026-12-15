package com.engineeringwithspringboot.webhooks.delivery.pipeline;

/**
 * Test seam (episode 7): runs after an attempt got its response and before the outcome is recorded. The system
 * tests throw from it to stand in for a worker that dies at that point: the receiver has the webhook, the delivery
 * is still in flight, and once its lease expires another worker sends it again. No bean in the application.
 */
public interface AttemptHook {

    AttemptHook NONE = (delivery, outcome) -> { };

    void afterResponse(Claimed delivery, Outcome outcome);
}
