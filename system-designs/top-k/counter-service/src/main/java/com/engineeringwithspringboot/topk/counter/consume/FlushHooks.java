package com.engineeringwithspringboot.topk.counter.consume;

/** Test seam (episode 5): runs after a flush's transaction committed, before the consumer moves on. */
public interface FlushHooks {

    void afterCommit(Flush flush);

    /** What a hook throws to make the consumer stop dead, as a kill -9 would: nothing more is written or committed. */
    final class Crash extends RuntimeException {
        public Crash(String message) {
            super(message);
        }
    }
}
