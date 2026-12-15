package com.engineeringwithspringboot.ml.featureengineering.serving;

import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;

/**
 * Episode 8: what the server does with an input whose distribution has moved away from training's. Beans are
 * named by their {@code ?guard=} key: {@code unguarded}, {@code guarded}.
 */
public interface DriftGuard {

    /** The inputs to score: as read, or with a drifted input made absent. */
    RawInputs check(RawInputs inputs);

    /** Start watching afresh (a new deployment). */
    void reset();
}
