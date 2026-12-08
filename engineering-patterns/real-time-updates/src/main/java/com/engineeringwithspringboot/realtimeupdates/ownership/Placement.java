package com.engineeringwithspringboot.realtimeupdates.ownership;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/** Episode 7: which instance owns a room, given the live members (sorted, as Membership gives them). */
interface Placement {

    String ownerOf(long roomId, List<String> members);

    /** A well-spread 64-bit hash (the first 8 bytes of MD5). Not for security, only for spreading keys. */
    static long hash(String key) {
        try {
            var digest = MessageDigest.getInstance("MD5").digest(key.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(digest).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
