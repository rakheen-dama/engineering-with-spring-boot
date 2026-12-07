package com.engineeringwithspringboot.scalingwrites.sharding;

import java.nio.charset.StandardCharsets;

/**
 * Hash slots the way Redis Cluster does it: CRC16 (XMODEM) of the key, modulo 16,384. Slots are
 * a fixed, fine-grained layer between keys and shards: keys never change slot, and resharding
 * means moving whole slots from one shard to another (episode 7).
 */
public final class Slots {

    public static final int COUNT = 16_384;

    /** A post id carries its owner's slot in the low 14 bits, so any shard can be found from the id. */
    public static final int ID_BITS = 14;

    public static int of(String key) {
        return crc16(key.getBytes(StandardCharsets.UTF_8)) % COUNT;
    }

    public static int ofUser(long userId) {
        return of("user:" + userId);
    }

    public static int ofPostId(long postId) {
        return (int) (postId & (COUNT - 1));
    }

    public static long postId(long sequence, int slot) {
        return (sequence << ID_BITS) | slot;
    }

    /** CRC16-CCITT (XMODEM): polynomial 0x1021, initial value 0. The same CRC Redis Cluster uses. */
    static int crc16(byte[] bytes) {
        int crc = 0;
        for (byte b : bytes) {
            crc ^= (b & 0xFF) << 8;
            for (int i = 0; i < 8; i++) {
                crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1;
            }
        }
        return crc & 0xFFFF;
    }

    private Slots() {
    }
}
