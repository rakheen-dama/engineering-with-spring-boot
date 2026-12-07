package com.engineeringwithspringboot.longrunningtasks.queue;

import com.engineeringwithspringboot.longrunningtasks.export.Renderer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Starts the workers for every queued strategy, plus the reaper and the sweeper. Workers are
 * platform threads, each standing in for a worker process: the OS shares the cores between
 * them however busy they are. With {@code longtasks.workers.enabled=false} none of this runs,
 * and the instance only accepts jobs.
 */
@Component
class WorkerPools implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(WorkerPools.class);

    private final List<QueuedExportStrategy> strategies;
    private final QueueParts parts;
    private final Renderer renderer;
    private final Reaper reaper;
    private final Sweeper sweeper;
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean running;
    private ScheduledExecutorService scheduler;
    private ScheduledExecutorService heartbeats;

    WorkerPools(List<QueuedExportStrategy> strategies, QueueParts parts, Renderer renderer, Reaper reaper,
                Sweeper sweeper) {
        this.strategies = strategies;
        this.parts = parts;
        this.renderer = renderer;
        this.reaper = reaper;
        this.sweeper = sweeper;
    }

    @Override
    public void start() {
        var props = parts.properties();
        if (!props.workers().enabled()) {
            log.info("Workers disabled: this instance only accepts jobs");
            return;
        }
        running = true;
        scheduler = Executors.newScheduledThreadPool(4, Thread.ofPlatform().name("lrt-scheduler-", 0).daemon().factory());
        // Heartbeats get their own threads: a slow sweep must never delay a beat past its lease.
        heartbeats = Executors.newScheduledThreadPool(2, Thread.ofPlatform().name("lrt-heartbeat-", 0).daemon().factory());
        for (var strategy : strategies) {
            for (var spec : strategy.pipeline().queues()) {
                for (int n = 0; n < spec.workers(); n++) {
                    var worker = new Worker(strategy, spec, parts, renderer, heartbeats, () -> running);
                    workers.add(Thread.ofPlatform().name("worker-%s-%s-%d".formatted(strategy.key(), spec.name(), n))
                            .daemon().start(worker));
                }
            }
            every(props.reaperInterval().toMillis(), () -> reaper.reap(strategy));
            every(props.sweeper().interval().toMillis(), () -> sweeper.sweep(strategy));
        }
        log.info("Started {} workers for {} queued strategies", workers.size(), strategies.size());
    }

    private void every(long millis, Runnable task) {
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.warn("background task failed: {}", e.toString());
            }
        }, millis, millis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void stop() {
        running = false;
        workers.forEach(Thread::interrupt);
        for (var worker : workers) {
            try {
                worker.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        workers.clear();
        if (scheduler != null) {
            scheduler.shutdownNow();
            heartbeats.shutdownNow();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
