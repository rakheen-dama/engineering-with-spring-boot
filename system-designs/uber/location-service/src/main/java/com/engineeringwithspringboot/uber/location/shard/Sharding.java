package com.engineeringwithspringboot.uber.location.shard;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/** Episode 10: which shard holds a driver's position, and which ones have to be asked who is near a place. */
public interface Sharding {

    /** One region's drivers, on one shard. */
    record Slot(int shard, String region) {
    }

    /** The region a position belongs to. */
    String region(double lat, double lng);

    Slot slot(String driverId, String region);

    List<Slot> around(double lat, double lng, int radiusMetres);

    /** Spreads keys evenly, the same way in every instance. */
    static int hash(String key, int shards) {
        try {
            var md5 = MessageDigest.getInstance("MD5").digest(key.getBytes(StandardCharsets.UTF_8));
            return (int) Long.remainderUnsigned(ByteBuffer.wrap(md5).getLong(), shards);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
