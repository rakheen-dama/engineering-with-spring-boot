package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.ShardNotReady;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.OutageLog;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Publishes every 2 s, whatever happened to the round before. A thread of its own and not a scheduled task: those leave traces. */
@Component
class PublishingLoop implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PublishingLoop.class);
    private static final Duration LAST_ROUND = Duration.ofSeconds(10);
    /** The very first one, until every partition has a mark, with room to spare. */
    private static final Duration A_START = Duration.ofSeconds(30);

    private final Publisher publisher;
    private final Duration every;
    private final Duration patience;
    private final Timer took;
    private final OutageLog outage = new OutageLog(log, "what a publication needs");
    private volatile CountDownLatch stopped;
    private Thread thread;
    // The rest is that thread's alone.
    private boolean startAfresh;
    private boolean errorIsSaid;
    /** Everything answers, and there has been nothing to publish since then. */
    private Long nothingSince;
    private boolean nothingIsSaid;

    @Autowired
    PublishingLoop(Publisher publisher, CounterProperties properties, MeterRegistry meters) {
        this(publisher, properties.publishEvery(), A_START, meters);
    }

    /** @param patience how long nothing may be published before it is said */
    PublishingLoop(Publisher publisher, Duration every, Duration patience, MeterRegistry meters) {
        this.publisher = publisher;
        this.every = every;
        this.patience = patience;
        this.took = Timer.builder("counter.publication").description("One publication, from its lock to Kafka's last answer").register(meters);
    }

    @Override
    public void start() {
        stopped = new CountDownLatch(1);
        thread = Thread.ofVirtual().name("publishing").start(this::run);
    }

    private void run() {
        try {
            long began;
            do {
                began = System.nanoTime();
                try {
                    round();
                } catch (Error e) {
                    // One more, while the first was being logged: the next round tries that again.
                }
            } while (!stopped.await(every.toNanos() - (System.nanoTime() - began), TimeUnit.NANOSECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void round() {
        long began = System.nanoTime();
        try {
            if (startAfresh) {
                publisher.forget();
                startAfresh = false;
            }
            if (publisher.publish()) {                                         // else another instance is at it
                took.record(System.nanoTime() - began, TimeUnit.NANOSECONDS);
                outage.answered();
                published();
            }
        } catch (Publisher.NotNow e) {
            nothingToPublish(e, began);
        } catch (ShardNotReady e) {
            log.debug("nothing is published yet: {}", e.getMessage());         // Shards has said why
        } catch (RuntimeException e) {
            outage.failed(e);
        } catch (Error e) {
            // Whatever it was, this thread is the only one that publishes. What it keeps in memory may be half written.
            startAfresh = true;
            if (!errorIsSaid) {
                log.error("a publication ended with an error; the next one starts afresh", e);
                errorIsSaid = true;
            }
        }
    }

    private void nothingToPublish(Publisher.NotNow why, long now) {
        if (nothingSince == null) {
            nothingSince = now;
        }
        if (!nothingIsSaid && now - nothingSince >= patience.toNanos()) {
            log.warn("this instance has published nothing for {} s: {}", (now - nothingSince) / 1_000_000_000, why.getMessage());
            nothingIsSaid = true;
        }
    }

    private void published() {
        if (errorIsSaid || nothingIsSaid) {
            log.info("publishing again");
        }
        errorIsSaid = false;
        nothingIsSaid = false;
        nothingSince = null;
    }

    /** Lets the round that is under way end. */
    @Override
    public void stop() {
        stopped.countDown();
        try {
            if (!thread.join(LAST_ROUND)) {
                thread.interrupt();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return thread != null && thread.isAlive();
    }
}
