package com.engineeringwithspringboot.consistenthashing.placement;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * The hash every placement uses: the first 8 bytes of MD5, as ketama (the memcached client that made the hash
 * ring popular) does. Well mixed, and the same in every JVM, unlike {@link String#hashCode()}.
 */
public final class Hashes {

    private static final ThreadLocal<MessageDigest> MD5 = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    });

    private Hashes() {
    }

    public static long hash64(String text) {
        return ByteBuffer.wrap(MD5.get().digest(text.getBytes(StandardCharsets.UTF_8))).getLong();
    }
}
