package com.engineeringwithspringboot.cassandra.support;

import java.util.concurrent.ThreadLocalRandom;

/** Fresh partition keys: tests share one cluster and never truncate. */
public final class Ids {

    public static long fresh() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }

    private Ids() {
    }
}
