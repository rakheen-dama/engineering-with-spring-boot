package com.engineeringwithspringboot.flink.pipeline;

/** Clicks for one key (a user, an ad) in one window [windowStart, windowEnd), epoch millis. */
public record WindowCount(String key, long windowStart, long windowEnd, long clicks) {
}
