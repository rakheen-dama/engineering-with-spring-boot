package com.engineeringwithspringboot.jobscheduler.worker.run;

import com.engineeringwithspringboot.jobscheduler.worker.WorkerProperties;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Episode 8. While a worker has a run, its message is hidden from the others for {@code worker.visibility-timeout}. That
 * should be short, or a dead worker's run waits for long; and longer than any run takes, or two workers do it at once.
 * It can only be both if the worker that has it keeps saying so.
 */
@Component
class Visibility implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(Visibility.class);
    private static final int BEATS_PER_TIMEOUT = 3;

    private final WorkerProperties properties;
    private final ScheduledExecutorService beats = Executors.newScheduledThreadPool(2,
            Thread.ofPlatform().daemon().name("heartbeat-", 0).factory());

    private final JobLocks locks;

    Visibility(JobLocks locks, WorkerProperties properties) {
        this.locks = locks;
        this.properties = properties;
    }

    /** Until it is closed. */
    Hidden keepHidden(Received received) {
        var hidden = new Hidden(received);
        switch (properties.visibility()) {
            case SHORT -> { }                                                  // ❌ the queue's timeout, whatever happens
            case LONG -> received.hideFor(properties.longVisibility());        // ❌ long enough for everything
            case HEARTBEAT -> hidden.start();
        }
        return hidden;
    }

    @Override
    public void destroy() {
        beats.shutdownNow();
    }

    final class Hidden implements AutoCloseable {

        private final Received received;
        private boolean closed;

        private Hidden(Received received) {
            this.received = received;
        }

        private void start() {
            next(properties.visibilityTimeout().dividedBy(BEATS_PER_TIMEOUT));
        }

        private void next(Duration in) {
            beats.schedule(() -> beat(in), in.toMillis(), TimeUnit.MILLISECONDS);
        }

        private synchronized void beat(Duration interval) {
            if (closed) {
                return;
            }
            try {
                received.hideFor(properties.visibilityTimeout());
                locks.extend(received, properties.visibilityTimeout());
            } catch (RuntimeException e) {
                log.warn("run {}: no heartbeat: {}", received.run().runId(), e.toString());
            }
            next(interval);
        }

        /** Waits for a beat under way: it would undo what is decided about the message next. */
        @Override
        public synchronized void close() {
            closed = true;
        }
    }
}
