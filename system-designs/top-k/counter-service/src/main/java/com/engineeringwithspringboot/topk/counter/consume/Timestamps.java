package com.engineeringwithspringboot.topk.counter.consume;

import java.time.Instant;
import java.time.InstantSource;

/** Episode 6: which time a view is counted at. */
public interface Timestamps {

    Instant of(View view);

    /**
     * ❌ When counter-service reads it. Right while it keeps up; after an outage or a backlog, minutes of views that
     * happened before 10:00 are counted in the 10:00 hour, when they are finally read.
     */
    static Timestamps arrival(InstantSource clock) {
        return view -> clock.instant();
    }

    /**
     * When the view happened (the player's {@code viewedAt}). A late view still lands in its own hour: the store
     * is the window's state, so a row can be added to after the hour has closed.
     */
    static Timestamps event() {
        return View::viewedAt;
    }
}
