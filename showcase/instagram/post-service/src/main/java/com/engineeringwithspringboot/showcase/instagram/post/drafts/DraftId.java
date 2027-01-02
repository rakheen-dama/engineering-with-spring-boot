package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** The same person and Idempotency-Key always mean the same draft, without anything to look up. */
final class DraftId {

    private DraftId() {
    }

    static String of(String person, String key) {
        try {
            var hash = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest((person + "\n" + key).getBytes(UTF_8)));
            return new UUID(hash.getLong() & ~0xF000L | 0x8000L,                                  // version 8
                    hash.getLong() & 0x3FFF_FFFF_FFFF_FFFFL | 0x8000_0000_0000_0000L).toString();     // RFC 9562's variant
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);              // every Java has it
        }
    }
}
