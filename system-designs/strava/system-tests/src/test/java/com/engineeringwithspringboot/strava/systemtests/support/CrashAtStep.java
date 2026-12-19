package com.engineeringwithspringboot.strava.systemtests.support;

import com.engineeringwithspringboot.strava.activity.archive.ArchiveHook;
import java.util.ArrayList;
import java.util.List;

/** The archive job's seam: the job dies right after its n-th step from when it was armed. */
public final class CrashAtStep implements ArchiveHook {

    public static final class Crash extends RuntimeException {

        Crash(String step) {
            super("crashed after '" + step + "' (test)");
        }
    }

    private final List<String> steps = new ArrayList<>();
    private int left = Integer.MAX_VALUE;

    public void arm(int step) {
        left = step;
    }

    /** The steps it crashed after so far. */
    public List<String> steps() {
        return steps;
    }

    @Override
    public void reached(String step) {
        if (--left == 0) {
            steps.add(step);
            throw new Crash(step);
        }
    }
}
