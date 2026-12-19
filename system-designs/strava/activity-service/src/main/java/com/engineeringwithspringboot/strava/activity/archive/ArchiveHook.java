package com.engineeringwithspringboot.strava.activity.archive;

/** Test-only seam: told after each step of a move, so a contract can crash the job there. None in the app. */
public interface ArchiveHook {

    void reached(String step);
}
