package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Duration;
import java.time.Instant;

/** How far these figures can be trusted to be new (contracts/freshness.md). The page adds {@code offline} itself. */
enum State {
    @JsonProperty("live") LIVE,
    @JsonProperty("catching-up") CATCHING_UP,
    @JsonProperty("stopped") STOPPED;

    private static final Duration RECENT = Duration.ofSeconds(10);

    static State at(Instant serverTime, Instant computedAt, Instant countedUpTo) {
        if (computedAt.plus(RECENT).isBefore(serverTime)) {
            return STOPPED;
        }
        return countedUpTo.plus(RECENT).isBefore(serverTime) ? CATCHING_UP : LIVE;
    }
}
