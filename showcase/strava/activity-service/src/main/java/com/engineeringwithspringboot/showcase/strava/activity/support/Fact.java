package com.engineeringwithspringboot.showcase.strava.activity.support;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** What the backend did, for "Behind the scenes" (contracts/README.md, "Facts", lists every key). The text is ready to show. */
public record Fact(String key, String text) {

    /** "1 point", "340 points". */
    public static String count(long n, String what) {
        return n + " " + what + (n == 1 ? "" : "s");
    }

    /** "640 bytes", "1.4 KB". */
    public static String size(long bytes) {
        return bytes < 1_000 ? count(bytes, "byte")
                : BigDecimal.valueOf(bytes, 3).setScale(1, RoundingMode.HALF_UP).toPlainString() + " KB";
    }
}
