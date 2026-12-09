package com.engineeringwithspringboot.timescaledb.db;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Holds TimescaleDB's scheduled jobs on some hypertables (or continuous aggregates) while the app does their work
 * itself. A replay calls the same procedures with past times; a policy running meanwhile against the wall clock
 * would refresh an overlapping window, or drop raw chunks the replay has not rolled up yet. A job already running
 * when the hold starts finishes its run.
 */
@Component
public class Jobs {

    private final JdbcClient jdbc;

    Jobs(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Runs {@code work} with every scheduled job on {@code relations} unscheduled, then schedules them again, even if
     * {@code work} or a pause fails. One hold at a time: a second replay would find the jobs already unscheduled,
     * hold nothing, and could be left running after the first one rescheduled them.
     */
    public synchronized <T> T held(List<String> relations, Supplier<T> work) {
        var jobs = jdbc.sql("""
                        SELECT job_id FROM timescaledb_information.jobs
                        WHERE hypertable_name = ANY(?::text[]) AND scheduled
                        """)
                .param(relations.toArray(String[]::new)).query(Integer.class).list();
        var paused = new ArrayList<Integer>();
        T result;
        try {
            for (var job : jobs) {
                schedule(job, false);
                paused.add(job);
            }
            result = work.get();
        } catch (RuntimeException failure) {
            // The replay's own failure stays the one thrown; a failed reschedule rides along with it.
            try {
                resume(paused);
            } catch (RuntimeException alsoStuck) {
                failure.addSuppressed(alsoStuck);
            }
            throw failure;
        }
        resume(paused);
        return result;
    }

    /** Every job gets its own attempt; one that can't be rescheduled doesn't strand the others. */
    private void resume(List<Integer> paused) {
        var stuck = new ArrayList<Integer>();
        RuntimeException first = null;
        for (var job : paused) {
            try {
                schedule(job, true);
            } catch (RuntimeException e) {
                stuck.add(job);
                if (first == null) first = e;
            }
        }
        if (first != null) {
            throw new IllegalStateException("jobs left unscheduled: " + stuck + " (alter_job(id, scheduled => true))", first);
        }
    }

    private void schedule(int job, boolean scheduled) {
        jdbc.sql("SELECT alter_job(?, scheduled => ?)").param(job).param(scheduled).query().singleRow();
    }
}
