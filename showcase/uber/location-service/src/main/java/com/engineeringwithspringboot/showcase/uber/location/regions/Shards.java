package com.engineeringwithspringboot.showcase.uber.location.regions;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Which server something is on: spread evenly, and the same way in every instance (contracts/redis.md). */
public final class Shards {

    private Shards() {
    }

    /** @param key a region, or a driver's id */
    public static int of(String key, int shards) {
        try {
            var md5 = MessageDigest.getInstance("MD5").digest(key.getBytes(StandardCharsets.UTF_8));
            return (int) Long.remainderUnsigned(ByteBuffer.wrap(md5).getLong(), shards);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
