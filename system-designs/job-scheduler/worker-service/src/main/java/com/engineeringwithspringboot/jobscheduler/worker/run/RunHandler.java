package com.engineeringwithspringboot.jobscheduler.worker.run;

import com.engineeringwithspringboot.jobscheduler.worker.WorkerProperties;
import com.engineeringwithspringboot.jobscheduler.worker.effects.Effects;
import com.engineeringwithspringboot.jobscheduler.worker.effects.TaskFailed;
import com.engineeringwithspringboot.jobscheduler.worker.trace.TraceContexts;
import java.time.Duration;
import java.time.InstantSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** One attempt at one run. */
@Component
class RunHandler {

    private static final Logger log = LoggerFactory.getLogger(RunHandler.class);

    private final Effects effects;
    private final Outcomes outcomes;
    private final Retries retries;
    private final Visibility visibility;
    private final JobLocks locks;
    private final TraceContexts traces;
    private final InstantSource clock;
    private final WorkerProperties properties;

    RunHandler(Effects effects, Outcomes outcomes, Retries retries, Visibility visibility, JobLocks locks,
               TraceContexts traces, InstantSource clock, WorkerProperties properties) {
        this.effects = effects;
        this.outcomes = outcomes;
        this.retries = retries;
        this.visibility = visibility;
        this.locks = locks;
        this.traces = traces;
        this.clock = clock;
        this.properties = properties;
    }

    void handle(Received received) {
        traces.continueTrace(received.traceparent(), "run " + received.run().task(), () -> {
            var lock = JobLocks.Answer.MINE;
            Exception failure = null;
            try (var _ = visibility.keepHidden(received)) {
                waitUntilDue(received.run());
                lock = locks.take(received, properties.visibilityTimeout());
                if (lock == JobLocks.Answer.MINE) {
                    outcomes.report(received, Outcomes.Status.RUNNING, null);
                    effects.perform(received.run(), received.attempt());
                }
            } catch (Exception e) {
                failure = e;
            }
            if (failure != null) {
                log.info("run {}, attempt {}: {}", received.run().runId(), received.attempt(), failure.toString());
                keepLockUntilNextAttempt(received);
                retries.failed(received, failure);
            } else if (lock == JobLocks.Answer.MINE) {
                outcomes.report(received, Outcomes.Status.DONE, null);       // before the delete: at least once, here too
                try {
                    received.delete();
                } finally {
                    locks.release(received);                                 // the run is over, whatever SQS says
                }
            } else {
                giveWay(received, lock);
            }
        });
    }

    /** Episode 3c: this run doesn't start. */
    private void giveWay(Received received, JobLocks.Answer lock) {
        if (lock == JobLocks.Answer.ANOTHER_RUN_IS_GOING) {
            if (received.attempt() == 1) {
                outcomes.report(received, Outcomes.Status.SKIPPED, null);
            } else {
                // Not skipped: it has been at work before, and lost its lock while it waited to be tried again.
                outcomes.report(received, Outcomes.Status.FAILED,
                        new TaskFailed("another run of the job began before this one could be tried again"));
            }
        }                                         // otherwise the run's other message will say what becomes of it
        received.delete();
    }

    /** A run that will be tried again is still going, also while it waits for that. */
    private void keepLockUntilNextAttempt(Received received) {
        if (received.attempt() >= properties.attempts()) {
            locks.release(received);
        } else {
            var pause = properties.backoff().get(received.attempt() - 1);
            locks.extend(received, pause.plus(properties.visibilityTimeout()));
        }
    }

    /** Normally the queue has done the waiting (episode 4b); this is for a run that came early. */
    private void waitUntilDue(RunMessage run) throws InterruptedException {
        for (var left = left(run); left.isPositive(); left = left(run)) {
            Thread.sleep(left.compareTo(Duration.ofMillis(100)) < 0 ? left.plusMillis(1) : Duration.ofMillis(100));
        }
    }

    private Duration left(RunMessage run) {
        return Duration.between(clock.instant(), run.due());
    }
}
