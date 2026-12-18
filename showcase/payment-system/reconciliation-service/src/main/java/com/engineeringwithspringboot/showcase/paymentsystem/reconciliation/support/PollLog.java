package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support;

import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;

/**
 * Runs a job that polls the database. While the database is away each poll fails the same way: the log gets one line when
 * that begins and one when it is over, not a stack trace every second. Any other failure is the caller's.
 */
public final class PollLog {

    private final Logger log;
    private final String job;
    private final AtomicBoolean away = new AtomicBoolean();

    public PollLog(Logger log, String job) {
        this.log = log;
        this.job = job;
    }

    public void poll(Runnable work) {
        try {
            work.run();
            if (away.compareAndSet(true, false)) {
                log.info("{}: the database is back", job);
            }
        } catch (RuntimeException e) {
            if (!DatabaseErrors.unavailable(e) && !DatabaseErrors.tooSlow(e)) {
                throw e;
            }
            if (away.compareAndSet(false, true)) {
                log.warn("{}: the database is unavailable; trying on quietly ({})", job, e.getClass().getSimpleName());
            }
        }
    }
}
