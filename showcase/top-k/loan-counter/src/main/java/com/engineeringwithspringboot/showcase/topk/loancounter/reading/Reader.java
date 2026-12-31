package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.CloseOptions;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.stereotype.Component;

/**
 * The thread that reads the loans. It never ends before the service does: a client that can't be made (Kafka's name isn't known,
 * say) or that breaks is made again, every second (gap 3).
 */
@Component
class Reader implements SmartLifecycle, Session.Listener {

    private static final Logger log = LoggerFactory.getLogger(Reader.class);

    private final Session.Tools tools;
    private final ConsumerFactory<?, ?> settings;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private Thread thread;
    private volatile long lastRound = System.nanoTime();
    private volatile boolean still;
    private volatile String refusal;

    Reader(Session.Tools tools, ConsumerFactory<?, ?> settings) {
        this.tools = tools;
        this.settings = settings;
    }

    private void run() {
        while (stopped.getCount() > 0) {
            KafkaConsumer<String, String> consumer = null;
            try {
                round();
                consumer = new KafkaConsumer<>(settings.getConfigurationProperties(), new StringDeserializer(), new StringDeserializer());
                new Session(tools, consumer, this).run(() -> stopped.getCount() == 0);
            } catch (RuntimeException e) {
                standsStill(e);
            } catch (Error e) {                       // the session writes nothing any more, and the next one begins where the shards are
                log.error("reading loans broke off; it begins again", e);
            } finally {
                close(consumer);
            }
            pause();
        }
    }

    /** Leaves the group, so that another instance needn't wait. */
    private static void close(KafkaConsumer<String, String> consumer) {
        try {
            if (consumer != null) {
                consumer.close(CloseOptions.timeout(Duration.ofSeconds(2)));
            }
        } catch (RuntimeException | Error e) {
            log.debug("closing the client", e);
        }
    }

    private void pause() {
        try {
            stopped.await(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------------------------------------------------------- what it tells

    @Override
    public void round() {
        lastRound = System.nanoTime();
    }

    @Override
    public void goesOn() {
        if (still) {
            still = false;
            log.info("counting goes on");
        }
    }

    @Override
    public void standsStill(RuntimeException why) {
        if (!still) {
            still = true;
            log.warn("counting stands still, and is tried again every second ({}: {})", why.getClass().getSimpleName(), why.getMessage());
        }
    }

    @Override
    public void cannotCount(String why) {
        if (why != null && !why.equals(refusal)) {
            log.error("nothing is counted: {}", why);
        }
        refusal = why;
    }

    /** What is wrong with the reading, for the readiness; empty if nothing is. */
    List<String> complaints() {
        if (System.nanoTime() - lastRound > Duration.ofSeconds(10).toNanos()) {
            return List.of("the reading thread is stuck");
        }
        var why = refusal;
        return why == null ? List.of() : List.of(why);
    }

    // ---------------------------------------------------------------- its life

    @Override
    public void start() {
        round();
        thread = Thread.ofPlatform().name("loans").start(this::run);
    }

    /** What was read is written, then the group is left. */
    @Override
    public void stop() {
        stopped.countDown();
        try {
            if (thread != null) {
                thread.join(Duration.ofSeconds(15));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return thread != null && thread.isAlive();
    }

    /** After the shards, so that it is stopped before them. */
    @Override
    public int getPhase() {
        return 100;
    }
}
