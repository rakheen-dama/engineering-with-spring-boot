package com.engineeringwithspringboot.scalingwrites.sharding;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesProperties;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * Episode 7: which shard owns each of the 16,384 slots, and which slots are being moved.
 *
 * <p>Every read and write of a slot runs under that slot's read lock; changing a slot's owner
 * takes its write lock. So a flip waits for writes already in flight on the old route, and no
 * write starts on the old route afterwards.
 *
 * <p>Demo shortcut: this map lives in one JVM. With several app instances it would live in a
 * coordination service (ZooKeeper, etcd), and every instance would have to see a change before
 * it takes effect. That is the hard part of resharding in production.
 */
@Component
public class Topology {

    /** Where a slot's reads and writes go. {@code movingTo} is set while the slot is migrating. */
    public record Route(int owner, Integer movingTo) {
    }

    private final int[] owner = new int[Slots.COUNT];
    private final Integer[] movingTo = new Integer[Slots.COUNT];
    private final ReentrantReadWriteLock[] locks = new ReentrantReadWriteLock[Slots.COUNT];
    private volatile int shards;

    public Topology(ScalingWritesProperties props) {
        for (int slot = 0; slot < Slots.COUNT; slot++) locks[slot] = new ReentrantReadWriteLock();
        reset(props.sharding().count());
    }

    /** Back to {@code shards} shards, slot % shards, nothing moving. */
    public void reset(int shards) {
        for (int slot = 0; slot < Slots.COUNT; slot++) {
            int s = slot;
            write(slot, () -> {
                owner[s] = s % shards;
                movingTo[s] = null;
            });
        }
        this.shards = shards;
    }

    public int shards() {
        return shards;
    }

    public void shards(int shards) {
        this.shards = shards;
    }

    public int ownerOf(int slot) {
        return route(slot, Route::owner);
    }

    /** Runs {@code work} with the slot's current route, holding its read lock. */
    public <T> T route(int slot, Function<Route, T> work) {
        var lock = locks[slot].readLock();
        lock.lock();
        try {
            return work.apply(new Route(owner[slot], movingTo[slot]));
        } finally {
            lock.unlock();
        }
    }

    /** From now on, writes to these slots go to the old owner AND the new one. */
    public void startMoving(Map<Integer, Integer> targets) {
        targets.forEach((slot, target) -> write(slot, () -> movingTo[slot] = target));
    }

    /** The new owner takes over: reads and writes go there only. */
    public void finishMoving(int slot) {
        write(slot, () -> {
            owner[slot] = movingTo[slot];
            movingTo[slot] = null;
        });
    }

    /** Points the slot somewhere else at once, data or no data (what the naive reshard does). */
    public void reassign(int slot, int shard) {
        write(slot, () -> owner[slot] = shard);
    }

    private void write(int slot, Runnable change) {
        var lock = locks[slot].writeLock();
        lock.lock();
        try {
            change.run();
        } finally {
            lock.unlock();
        }
    }
}
