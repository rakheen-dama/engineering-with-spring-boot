package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ReconciliationProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.NoAnswer;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.InvalidInput;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.PollLog;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.trace.TraceContexts;
import jakarta.annotation.PreDestroy;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** When a day's file is processed: every night for the day before, and whenever the operator asks. */
@Component
public class SettlementRunner {

    private static final Logger log = LoggerFactory.getLogger(SettlementRunner.class);

    private final Runs runs;
    private final Settlement settlement;
    private final TraceContexts traces;
    private final boolean scheduled;
    private final PollLog polls = new PollLog(log, "interrupted settlement runs");
    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean stopping;

    SettlementRunner(Runs runs, Settlement settlement, TraceContexts traces, ReconciliationProperties properties) {
        this.runs = runs;
        this.settlement = settlement;
        this.traces = traces;
        this.scheduled = properties.settlement().scheduled();
    }

    /** Claims the date and goes on in the background; {@code date} null: today. */
    public Runs.Run start(LocalDate date, String by) {
        var today = LocalDate.now(ZoneOffset.UTC);
        var day = date == null ? today : date;
        if (day.isAfter(today) || day.getYear() < 2000) {
            throw new InvalidInput("date", "must be a day since 2000 that has begun (UTC)");
        }
        var run = runs.start(day, by);
        background.execute(() -> work(run));
        return run;
    }

    /** Every instance gets here at the same time; one of them runs the day. */
    @Scheduled(cron = "${reconciliation.settlement.cron}", zone = "UTC")
    void daily() {
        var yesterday = LocalDate.now(ZoneOffset.UTC).minusDays(1);
        if (!scheduled || runs.completed(yesterday)) {
            return;
        }
        try {
            start(yesterday, "schedule");
        } catch (Refused e) {
            log.info("settlement {}: already running", yesterday);
        }
    }

    /** So that a run whose process died doesn't look alive for ever. */
    @Scheduled(fixedDelay = 30_000)
    void closeInterrupted() {
        polls.poll(() -> {
            if (runs.closeInterrupted() > 0) {
                log.warn("a settlement run was interrupted: its process died. Run its day again");
            }
        });
    }

    private void work(Runs.Run run) {
        try {
            traces.continueTrace(null, "settlement run", () -> {
                settlement.run(run, () -> checkpoint(run));
                return null;
            });
            log.info("settlement {} done", run.date());
        } catch (Stopping e) {
            fail(run, "interrupted");
        } catch (NoAnswer e) {
            log.warn("settlement {} failed: {}", run.date(), e.getMessage());
            fail(run, e.code());
        } catch (Runs.Lost e) {
            log.warn("settlement {}: run {} was taken over", run.date(), run.id());
        } catch (RuntimeException e) {
            log.error("settlement {} failed", run.date(), e);
            fail(run, "unexpected");
        }
    }

    private void fail(Runs.Run run, String error) {
        try {
            runs.failed(run, error);
        } catch (RuntimeException e) {
            log.warn("settlement {}: the failure of run {} could not be recorded; it counts as interrupted in 2 minutes",
                    run.date(), run.id());
        }
    }

    private void checkpoint(Runs.Run run) {
        if (stopping) {
            throw new Stopping();
        }
        runs.alive(run);
    }

    /** On shutdown: a run ends after the step it is in, and says so. */
    @PreDestroy
    void stop() {
        stopping = true;
        background.close();
    }

    private static class Stopping extends RuntimeException {
        Stopping() {
            super("shutting down", null, false, false);
        }
    }
}
