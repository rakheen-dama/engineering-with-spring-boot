package com.engineeringwithspringboot.showcase.uber.ride.support;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * What the backend did, for "Behind the scenes" (contracts/README.md, "Facts", lists every key). The text is ready to show;
 * where it says {@code {at}} the page puts the time.
 */
public record Fact(String key, String text, @JsonInclude(JsonInclude.Include.NON_NULL) Instant at) {

    public Fact(String key, String text) {
        this(key, text, null);
    }

    /** "1 driver", "2 drivers". */
    public static String count(long n, String what) {
        return n + " " + what + (n == 1 ? "" : "s");
    }
}
