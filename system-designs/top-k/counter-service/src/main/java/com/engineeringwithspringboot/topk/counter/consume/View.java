package com.engineeringwithspringboot.topk.counter.consume;

import java.time.Instant;

/** A view as counter-service reads it from the topic (contracts/events/view.schema.json). Its own record. */
public record View(String videoId, String viewerId, Instant viewedAt, Instant receivedAt) {
}
