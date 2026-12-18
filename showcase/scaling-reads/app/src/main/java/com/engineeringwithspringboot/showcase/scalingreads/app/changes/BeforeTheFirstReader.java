package com.engineeringwithspringboot.showcase.scalingreads.app.changes;

import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Looks at Redis once before the port is opened. A new instance doesn't trust it until every open note is applied, and
 * without this its first readers would come before that and rebuild pages that can't be stored. If Redis is away this
 * takes a second at most, and the instance starts without it.
 */
@Component
class BeforeTheFirstReader implements SmartLifecycle {

    private final Sweeper sweeper;
    private volatile boolean running;

    BeforeTheFirstReader(Sweeper sweeper) {
        this.sweeper = sweeper;
    }

    @Override
    public void start() {
        sweeper.sweep();
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE - 1;
    }
}
