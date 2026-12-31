package com.engineeringwithspringboot.showcase.uber.city.push;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.uber.city.support.Refused;
import com.engineeringwithspringboot.showcase.uber.city.support.Refused.Code;
import java.io.IOException;
import java.io.OutputStream;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The phones that are listening (contracts/phone.md, "Push"). Each open stream has a queue and a thread of its own, so that one
 * whose phone has stopped reading holds up nobody: neither the others nor whoever sends.
 */
@Component
class PushStreams {

    static final int MOST = 400;                                    // two gateways' worth
    private static final Duration BEAT = Duration.ofSeconds(2);     // the gateway gives up after 5 s without a byte
    private static final Duration LONGEST = Duration.ofMinutes(10);
    private static final String END = "";

    private final Set<Stream> open = ConcurrentHashMap.newKeySet();
    private final Semaphore places = new Semaphore(MOST);
    private final JsonMapper json;
    private volatile boolean closing;

    PushStreams(JsonMapper json) {
        this.json = json;
    }

    /**
     * From now on this driver's messages are kept for it, until it is written or given up.
     *
     * @throws Refused {@code busy} if there are too many
     */
    Stream open(String driverId) {
        if (closing || !places.tryAcquire()) {
            throw new Refused(Code.BUSY);
        }
        var stream = new Stream(driverId);
        open.add(stream);
        return stream;
    }

    /** To all of the driver's phones that are listening. Nothing is kept for later. */
    void send(String driverId, Push push) {
        var event = "event: offer\ndata: " + json.writeValueAsString(push) + "\n\n";
        for (var stream : open) {
            if (stream.driverId.equals(driverId)) {
                stream.add(event);
            }
        }
    }

    int listening() {
        return open.size();
    }

    /** Else a graceful stop would wait for them. */
    @EventListener(ContextClosedEvent.class)
    void close() {
        closing = true;
        open.forEach(stream -> stream.add(END));
    }

    final class Stream {

        private final String driverId;
        private final BlockingQueue<String> events = new LinkedBlockingQueue<>(100);
        private volatile boolean full;

        private Stream(String driverId) {
            this.driverId = driverId;
        }

        /** A phone that is a hundred messages behind has its stream ended: it opens another one, and looks. */
        private void add(String event) {
            if (!events.offer(event)) {
                full = true;
            }
        }

        /** Until ten minutes are over, the phone has gone or the city stops. */
        void writeTo(OutputStream phone) throws IOException {
            try {
                long end = System.nanoTime() + LONGEST.toNanos();
                write(phone, "event: ready\ndata: {}\n\n");
                while (!full && !closing && System.nanoTime() < end) {
                    var event = events.poll(BEAT.toMillis(), TimeUnit.MILLISECONDS);
                    if (event != null && event.equals(END)) {
                        return;
                    }
                    write(phone, event == null ? ": beat\n\n" : event);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                giveUp();
            }
        }

        void giveUp() {
            if (open.remove(this)) {
                places.release();
            }
        }

        private static void write(OutputStream phone, String event) throws IOException {
            phone.write(event.getBytes(UTF_8));
            phone.flush();
        }
    }
}
