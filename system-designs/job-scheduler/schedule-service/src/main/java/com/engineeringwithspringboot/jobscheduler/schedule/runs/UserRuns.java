package com.engineeringwithspringboot.jobscheduler.schedule.runs;

import java.util.List;

/** Episode 2b: one user's runs, the latest due first. */
public interface UserRuns {

    /** {@code next}: hand it in again as {@code before} for the runs that follow; null at the end. */
    record Page(List<Run> runs, String next) {
    }

    /** {@code status}, {@code before}: null for all, and from the top. */
    Page page(String userId, RunStatus status, String before, int size);
}
