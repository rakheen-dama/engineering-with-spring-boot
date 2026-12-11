package com.engineeringwithspringboot.consistenthashing.placement;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * The hash every placement uses: the first 8 bytes of MD5, as ketama (the memcached client that made the hash
 * ring popular) does. 64 bits and well mixed: similar names ({@code node-1#0}, {@code node-1#1}) land far apart.
 * {@link String#hashCode()} is the same in every JVM too, but it has 32 bits and gives similar strings similar values.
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
