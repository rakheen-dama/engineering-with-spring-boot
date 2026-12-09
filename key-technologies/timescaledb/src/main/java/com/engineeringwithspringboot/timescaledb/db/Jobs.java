package com.engineeringwithspringboot.timescaledb.db;

import java.util.List;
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

    /** Runs {@code work} with every scheduled job on {@code relations} unscheduled, then schedules them again. */
    public <T> T held(List<String> relations, java.util.function.Supplier<T> work) {
        var held = jdbc.sql("""
                        SELECT job_id FROM timescaledb_information.jobs
                        WHERE hypertable_name = ANY(?::text[]) AND scheduled
                        """)
                .param(relations.toArray(String[]::new)).query(Integer.class).list();
        held.forEach(job -> schedule(job, false));
        try {
            return work.get();
        } finally {
            held.forEach(job -> schedule(job, true));
        }
    }

    private void schedule(int job, boolean scheduled) {
        jdbc.sql("SELECT alter_job(?, scheduled => ?)").param(job).param(scheduled).query().singleRow();
    }
}
