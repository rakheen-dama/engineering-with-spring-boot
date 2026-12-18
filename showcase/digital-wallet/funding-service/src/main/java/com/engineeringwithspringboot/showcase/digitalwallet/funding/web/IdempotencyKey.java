package com.engineeringwithspringboot.showcase.digitalwallet.funding.web;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.InvalidInput;
import java.util.regex.Pattern;

/** Names one request of one person for one path. Required. */
public final class IdempotencyKey {

    public static final String HEADER = "Idempotency-Key";
    private static final Pattern SHAPE = Pattern.compile("[!-~]{1,255}");

    private IdempotencyKey() {
    }

    public static String of(String header) {
        if (header == null) {
            throw new InvalidInput(HEADER, "is required");
        }
        if (!SHAPE.matcher(header).matches()) {
            throw new InvalidInput(HEADER, "must be 1 to 255 printable characters without blanks");
        }
        return header;
    }
}
