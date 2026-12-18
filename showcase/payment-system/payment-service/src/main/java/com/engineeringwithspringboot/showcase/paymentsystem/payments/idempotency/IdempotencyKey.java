package com.engineeringwithspringboot.showcase.paymentsystem.payments.idempotency;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.InvalidInput;
import java.util.regex.Pattern;

/** The key a merchant sent with a POST, and a hash of the request it came with. */
public record IdempotencyKey(String key, String requestHash) {

    public static final String HEADER = "Idempotency-Key";

    private static final Pattern SHAPE = Pattern.compile("[!-~]{1,255}");

    /** Null when the merchant sent none. */
    public static IdempotencyKey of(String header, String path, byte[] body) {
        if (header == null) {
            return null;
        }
        if (!SHAPE.matcher(header).matches()) {
            throw new InvalidInput(HEADER, "must be 1 to 255 visible ASCII characters");
        }
        return new IdempotencyKey(header, Ids.sha256("POST " + path + "\n", body));
    }
}
