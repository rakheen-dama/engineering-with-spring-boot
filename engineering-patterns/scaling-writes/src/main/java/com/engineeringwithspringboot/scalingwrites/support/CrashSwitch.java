package com.engineeringwithspringboot.scalingwrites.support;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * An explicit, documented demo knob (see CLAUDE.md). A test arms it to make one strategy's
 * writer "die" once, at a named moment, the way a process dies to kill -9 or an OOM. Does
 * nothing unless armed.
 */
@Component
public class CrashSwitch {

    public enum Moment {
        /** The writer holds a batch it already acknowledged, and dies before committing it. */
        BEFORE_COMMIT,
        /** The batch is committed in Postgres; the writer dies before telling anyone else. */
        AFTER_COMMIT,
        /**
         * A Kafka-to-Kafka stage (episode 9b) has sent its output downstream, and dies before
         * recording that it consumed the input. The input will be delivered to it again.
         */
        AFTER_SEND
    }

    private record Armed(String strategy, Moment moment) {
    }

    private final Set<Armed> armed = ConcurrentHashMap.newKeySet();

    public void arm(String strategy, Moment moment) {
        armed.add(new Armed(strategy, moment));
    }

    public boolean isArmed(String strategy, Moment moment) {
        return armed.contains(new Armed(strategy, moment));
    }

    public void maybeCrash(String strategy, Moment moment) {
        if (armed.remove(new Armed(strategy, moment))) {
            throw new SimulatedCrashException(strategy + " died " + moment);
        }
    }

    public static class SimulatedCrashException extends RuntimeException {

        SimulatedCrashException(String message) {
            super(message);
        }
    }
}
