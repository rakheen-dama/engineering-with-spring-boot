package com.engineeringwithspringboot.topk.counter.consume;

import java.util.List;

/** Episode 4: when polled views become writes. */
public interface Ingest {

    /** Takes one poll's views (possibly none); returns what to write now, one transaction per flush. */
    List<Flush> add(List<Polled> views);

    /** Everything still pending (partitions revoked, or shutting down). */
    List<Flush> drain();

    /** Forgets pending views: a write failed, and the consumer goes back to the last written position. */
    void reset();

    /** True when every view polled so far has been written. */
    boolean idle();
}
