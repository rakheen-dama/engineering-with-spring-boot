package com.engineeringwithspringboot.showcase.topk.loancounter.shards;

/** A shard that hasn't been reached and brought up to date since the start. */
public final class ShardNotReady extends RuntimeException {

    ShardNotReady(int shard) {
        super("shard " + shard + " isn't ready yet");
    }
}
