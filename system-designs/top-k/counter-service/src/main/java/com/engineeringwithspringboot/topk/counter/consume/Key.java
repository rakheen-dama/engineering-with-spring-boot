package com.engineeringwithspringboot.topk.counter.consume;

import java.time.Instant;

/** What views are summed by before they are written: a video, in one minute. Every grain is rolled up from it. */
public record Key(String videoId, Instant minute) {
}
