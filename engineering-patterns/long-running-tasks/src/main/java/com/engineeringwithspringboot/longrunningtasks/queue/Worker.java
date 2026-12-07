package com.engineeringwithspringboot.longrunningtasks.queue;

import com.engineeringwithspringboot.longrunningtasks.demo.SimulatedCrash;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import com.engineeringwithspringboot.longrunningtasks.export.Overrun;
import com.engineeringwithspringboot.longrunningtasks.export.Renderer;
import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One worker: take an id, claim the job in Postgres, render it, record the result, acknowledge.
 * Think of each one as its own process. When it "dies" ({@link SimulatedCrash}) the job it held
 * is simply abandoned, and a fresh worker starts in its place.
 */
final class Worker implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(Worker.class);
    private static final Duration BACKOFF = Duration.ofMillis(500);

    private final QueuedExportStrategy strategy;
    private final QueueSpec spec;
    private final QueueParts parts;
    private final Renderer renderer;
    private final ScheduledExecutorService heartbeats;
    private final BooleanSupplier running;

    Worker(QueuedExportStrategy strategy, QueueSpec spec, QueueParts parts, Renderer renderer,
           ScheduledExecutorService heartbeats, BooleanSupplier running) {
        this.strategy = strategy;
        this.spec = spec;
        this.parts = parts;
        this.renderer = renderer;
        this.heartbeats = heartbeats;
        this.running = running;
    }

    @Override
    public void run() {
        while (running.getAsBoolean()) {
            try {
                takeOne();
            } catch (SimulatedCrash crash) {
                log.info("[{}] {}. A replacement worker starts.", strategy.key(), crash.getMessage());
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                // Redis or Postgres is unavailable (or Redis is out of memory): wait and try again.
                log.warn("[{}] worker could not take a job: {}", strategy.key(), e.toString());
                if (!pause(BACKOFF)) {
                    return;
                }
            }
        }
    }

    private void takeOne() throws InterruptedException {
        parts.failures().awaitWorkersReleased(); // demo knob: "the database is slow"
        switch (parts.queue().take(strategy.key(), spec.name(), lease())) {
            case JobQueue.Taken.Empty empty -> {
                if (!pause(parts.properties().workers().pollInterval())) {
                    throw new InterruptedException();
                }
            }
            case JobQueue.Taken.Duplicate duplicate -> { } // someone already holds this job
            case JobQueue.Taken.Id(long jobId) -> work(jobId);
        }
    }

    private void work(long jobId) {
        var pipeline = strategy.pipeline();
        var claimed = parts.jobs().claim(jobId, strategy.key(), spec.name(), pipeline.maxAttempts());
        if (claimed.isEmpty() || claimed.get().status() == Job.Status.DEAD) {
            claimed.ifPresent(job -> log.info("[{}] job {} buried after {} attempts", strategy.key(), jobId, job.attempts()));
            parts.queue().ack(strategy.key(), spec.name(), jobId); // finished, buried, or moved: not ours
            return;
        }
        var job = claimed.get();
        ScheduledFuture<?> heartbeat = pipeline.liveness() == Liveness.HEARTBEAT ? startHeartbeat(jobId) : null;
        try {
            String result = renderer.render(job, spec.maxRunTime());
            parts.jobs().complete(jobId, result);
            parts.queue().ack(strategy.key(), spec.name(), jobId);
        } catch (Overrun overrun) {
            // Episode 7: too long for this queue. Hand it to the queue built for long jobs.
            parts.jobs().moveToQueue(jobId, spec.overflowTo());
            parts.queue().release(strategy.key(), spec.name(), spec.overflowTo(), jobId);
            parts.jobs().markEnqueued(jobId);
        } catch (RuntimeException e) {
            // An ordinary failure: give the job back now. The next claim counts the attempt.
            log.info("[{}] job {} failed on attempt {}: {}", strategy.key(), jobId, job.attempts(), e.toString());
            parts.queue().release(strategy.key(), spec.name(), spec.name(), jobId);
        } finally {
            if (heartbeat != null) {
                heartbeat.cancel(false); // a dead worker stops beating too
            }
        }
    }

    /** Episode 3: while this worker is alive, keep pushing the job's lease forward. */
    private ScheduledFuture<?> startHeartbeat(long jobId) {
        long every = parts.properties().heartbeatInterval().toMillis();
        return heartbeats.scheduleAtFixedRate(() -> {
            try {
                if (!parts.queue().beat(strategy.key(), spec.name(), jobId, parts.properties().lease())) {
                    log.warn("[{}] job {}: lease lost, another worker may be running it", strategy.key(), jobId);
                }
            } catch (RuntimeException e) {
                log.warn("[{}] job {}: heartbeat failed: {}", strategy.key(), jobId, e.toString());
            }
        }, every, every, TimeUnit.MILLISECONDS);
    }

    private Duration lease() {
        return strategy.pipeline().liveness() == Liveness.NONE ? Duration.ZERO : parts.properties().lease();
    }

    private static boolean pause(Duration duration) {
        try {
            Thread.sleep(duration);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
