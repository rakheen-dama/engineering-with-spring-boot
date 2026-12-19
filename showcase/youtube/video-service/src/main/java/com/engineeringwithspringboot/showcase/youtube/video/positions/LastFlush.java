package com.engineeringwithspringboot.showcase.youtube.video.positions;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * One more flush when the service is told to stop: Redis may be stopped next, and with it goes what only Redis has. It
 * comes after the web server has finished the requests under way, and before the connections to Redis (phase 0) and Postgres
 * (after all phases) close. If one of them is gone already, the stop goes on without it.
 */
@Component
class LastFlush implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(LastFlush.class);
    /** Docker kills a container 30 s after telling it to stop, and the web server may have used some of them. */
    private static final Duration AT_MOST = Duration.ofSeconds(5);
    /** The higher a phase, the earlier it stops. */
    private static final int AFTER_THE_WEB_SERVER = WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE - 1024;

    private final Flusher flusher;
    private volatile boolean running;

    LastFlush(Flusher flusher) {
        this.flusher = flusher;
    }

    @Override
    public void start() {
        running = true;
    }

    /** On a thread of its own: a Postgres that stands still would hold this one for longer than there is. */
    @Override
    public void stop() {
        running = false;
        var flush = Thread.ofVirtual().name("last-flush").start(this::flush);
        try {
            if (!flush.join(AT_MOST)) {
                log.warn("the last positions weren't saved within {} s; Redis still has them", AT_MOST.toSeconds());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void flush() {
        try {
            flusher.flush();
        } catch (RuntimeException e) {
            log.warn("the last positions weren't saved ({})", e.getClass().getSimpleName());
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return AFTER_THE_WEB_SERVER;
    }
}
