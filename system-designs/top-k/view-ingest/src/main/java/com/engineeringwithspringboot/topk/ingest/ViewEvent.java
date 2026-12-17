package com.engineeringwithspringboot.topk.ingest;

import java.time.Instant;

/**
 * One view, as it goes onto the topic (contracts/events/view.schema.json).
 *
 * @param viewedAt   when the view happened, by the player (event time)
 * @param receivedAt when this service took it
 */
public record ViewEvent(String videoId, String viewerId, Instant viewedAt, Instant receivedAt) {
}
