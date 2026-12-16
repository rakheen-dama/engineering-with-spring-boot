package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** A P2P transfer as the client asked for it, with the client's idempotency key (or null). */
public record TransferRequest(String from, String to, long amount, String idempotencyKey) {

    /** What a retry must repeat exactly: the same key with a different request is refused, not replayed. */
    public String hash() {
        try {
            var digest = MessageDigest.getInstance("SHA-256")
                    .digest((from + "|" + to + "|" + amount).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
