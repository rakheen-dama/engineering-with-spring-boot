package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The delivery log as the merchant reads it through the gateway. */
public final class DeliveryViews {

    private DeliveryViews() {
    }

    /**
     * @param subject     what the event is about (the order id), if it says
     * @param lastOutcome the last recorded attempt's result: "HTTP 500", or the error ("timeout", ...)
     */
    public record Summary(long id, String eventId, String eventType, String subject, UUID endpointId, String status,
                          int attempts, Instant nextAttemptAt, Instant createdAt, Instant finishedAt,
                          String lastOutcome) {
    }

    /** @param nextBefore pass as {@code before} for the next (older) page; null on the last page */
    public record Page(List<Summary> items, Long nextBefore, int maxAttempts) {
    }

    /** @param statuses null for any */
    public record Filter(UUID endpointId, List<String> statuses, String subject, String eventType) {
    }

    /** One attempt as recorded: an HTTP status, or an error when there was no response. */
    public record Attempt(int attempt, Instant startedAt, int durationMs, Integer statusCode, String error,
                          String responseBody, Instant nextAttemptAt) {
    }

    /**
     * @param occurredAt     when the order changed (the event's timestamp)
     * @param receivedAt     when this service received the event
     * @param fanOut         deliveries made from the same event (one per subscribed endpoint)
     * @param claim          claims so far, never reset: only the current claim may change the delivery
     * @param retryCeilingMs while pending a retry: the longest delay the backoff could have chosen
     */
    public record Detail(Summary delivery, String payload, Instant occurredAt, Instant receivedAt, int fanOut,
                         long claim, Instant leaseUntil, int maxAttempts, Long retryCeilingMs, List<Attempt> attempts,
                         List<Timeline.Entry> timeline) {
    }
}
