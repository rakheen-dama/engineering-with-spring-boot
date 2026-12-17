package com.engineeringwithspringboot.topk.counter.publish;

import com.engineeringwithspringboot.topk.counter.window.Ranked;
import java.time.Instant;
import java.util.List;

/**
 * A window's top K as computed at {@code asOf} (contracts/events/snapshot.schema.json): what topk-service serves.
 *
 * @param start the window's start ({@code 1970-01-01T00:00:00Z} for all time)
 * @param end   its end (for all time, {@code asOf})
 */
public record Snapshot(String window, Instant start, Instant end, Instant asOf, List<Ranked> videos) {
}
