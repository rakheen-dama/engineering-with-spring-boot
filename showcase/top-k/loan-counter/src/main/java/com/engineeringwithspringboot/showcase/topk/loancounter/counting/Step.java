package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import java.time.Instant;

/**
 * How far a flush brings a partition.
 *
 * @param topicId of the topic that was read
 * @param from    where it stood after the flush before
 * @param to      the reader's position now: commit markers and what was aborted are behind it, too
 * @param mark    everything answered before it lies before {@code to}; null: nothing new is known
 */
public record Step(int partition, String topicId, long from, long to, Instant mark) {
}
