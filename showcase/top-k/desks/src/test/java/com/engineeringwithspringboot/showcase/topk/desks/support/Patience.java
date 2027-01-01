package com.engineeringwithspringboot.showcase.topk.desks.support;

import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;

/** Waiting for something that a busy machine may refuse to say for a moment. */
public final class Patience {

    /** "Not now": a 503, which passes. */
    public static final class NotNow extends RuntimeException {
        public NotNow(String what) {
            super(what);
        }
    }

    private Patience() {
    }

    /** As Awaitility's, with the same limits; {@link NotNow} is a "no" and not the end. */
    public static ConditionFactory await() {
        return Awaitility.await().ignoreExceptionsInstanceOf(NotNow.class);
    }
}
