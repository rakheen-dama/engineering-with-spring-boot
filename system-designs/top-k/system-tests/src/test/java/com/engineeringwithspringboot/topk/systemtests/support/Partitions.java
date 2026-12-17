package com.engineeringwithspringboot.topk.systemtests.support;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.common.utils.Utils;

/** Which partition Kafka's producer puts a keyed record in: murmur2 of the key, modulo the partitions. */
public final class Partitions {

    private Partitions() {
    }

    public static int of(String key, int partitions) {
        return Utils.toPositive(Utils.murmur2(key.getBytes(StandardCharsets.UTF_8))) % partitions;
    }

    /** A key starting with {@code prefix} that lands in {@code partition}. */
    public static String keyIn(String prefix, int partition, int partitions) {
        for (int i = 0; ; i++) {
            var key = prefix + "-" + i;
            if (of(key, partitions) == partition) {
                return key;
            }
        }
    }
}
