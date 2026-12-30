package com.engineeringwithspringboot.jobscheduler.schedule.watch;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Role;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Ticks every {@code schedule.tick-every}, in the watcher role; never if that is zero (the system tests tick by hand).
 * Leases aren't given back when it stops: a crash can't do that either, and nothing is late if they run out.
 */
@Component
class WatcherLoop implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(WatcherLoop.class);

    private final Watcher watcher;
    private final Duration every;
    private final boolean watches;
    private volatile Thread thread;

    WatcherLoop(Watcher watcher, ScheduleProperties properties) {
        this.watcher = watcher;
        this.every = properties.tickEvery();
        this.watches = properties.roles().contains(Role.WATCHER) && !every.isZero();
    }

    @Override
    public void start() {
        if (watches) {
            thread = Thread.ofPlatform().name("watcher").start(this::run);
        }
    }

    private void run() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                watcher.tick();
            } catch (RuntimeException e) {
                log.warn("the watcher's tick failed: {}", e.toString());
            }
            try {
                Thread.sleep(every);
            } catch (InterruptedException stopped) {
                return;
            }
        }
    }

    @Override
    public void stop() {
        var stopping = thread;
        thread = null;
        if (stopping != null) {
            stopping.interrupt();
            try {
                stopping.join(Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return thread != null;
    }
}
