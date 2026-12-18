package com.engineeringwithspringboot.showcase.digitalwallet.outside.events;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.OutsideProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.events.Events.Attempt;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Http;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.PollLog;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.TraceContexts;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Sends events to Pennywell's public address, each try signed anew (contracts/events.md). */
@Component
public class Sender {

    private static final Logger log = LoggerFactory.getLogger(Sender.class);
    private static final Duration CONNECT = Duration.ofSeconds(2);
    private static final Duration PATIENCE = Duration.ofSeconds(12);    // a call to sendLost has 25 s at the gateway

    private final Events events;
    private final TraceContexts traces;
    private final RestClient client;
    private final String secret;
    private final Semaphore free;
    private final ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor();
    private final PollLog polls = new PollLog(log, "events");
    private final AtomicBoolean unheard = new AtomicBoolean();

    Sender(Events events, TraceContexts traces, RestClient.Builder builder, OutsideProperties properties) {
        this.events = events;
        this.traces = traces;
        this.client = Http.client(builder, properties.events().url(), CONNECT, properties.events().timeout());
        this.secret = properties.events().secret();
        this.free = new Semaphore(properties.events().atOnce());
    }

    @Scheduled(fixedDelayString = "${outside.events.send-every}")
    void sendDue() {
        polls.poll(() -> {
            int places = free.availablePermits();
            if (places == 0) {
                return;
            }
            for (var attempt : events.claimDue(places)) {
                free.acquireUninterruptibly();
                senders.execute(() -> {
                    try {
                        send(attempt);
                    } catch (RuntimeException e) {
                        log.warn("{}: how the try ended wasn't recorded, so it is made again ({})", attempt.id(),
                                e.getClass().getSimpleName());
                    } finally {
                        free.release();
                    }
                });
            }
        });
    }

    /**
     * Sends every lost event after all, oldest first, and returns when each has been tried once. When Pennywell takes so
     * long to answer that whoever pressed the button would stop waiting, the rest is sent in the background.
     */
    public int sendLost() {
        var until = Instant.now().plus(PATIENCE);
        int sent = 0;
        for (var seq : events.lost()) {
            if (Instant.now().isAfter(until)) {
                sent += events.sendLater(seq) ? 1 : 0;
                continue;
            }
            var attempt = events.claimLost(seq);
            if (attempt.isPresent()) {
                send(attempt.get());
                sent++;
            }
        }
        return sent;
    }

    private void send(Attempt attempt) {
        traces.continueTrace(attempt.traceparent(), "network event", () -> {
            if (post(attempt.body().getBytes(UTF_8))) {
                events.delivered(attempt);
            } else {
                events.notDelivered(attempt);
            }
        });
    }

    private boolean post(byte[] body) {
        boolean taken;
        String why;
        try {
            var status = client.post().contentType(MediaType.APPLICATION_JSON)
                    .header(Signature.HEADER, Signature.of(secret, Instant.now(), body)).body(body)
                    .retrieve().onStatus(s -> true, (request, response) -> { }).toBodilessEntity().getStatusCode();
            taken = status.is2xxSuccessful();
            why = "it answered " + status.value();
        } catch (RestClientException e) {
            taken = false;
            why = e.getClass().getSimpleName();
        }
        if (!taken && unheard.compareAndSet(false, true)) {
            log.warn("Pennywell doesn't take events ({}); trying each again quietly", why);
        } else if (taken && unheard.compareAndSet(true, false)) {
            log.info("Pennywell takes events again");
        }
        return taken;
    }

    @PreDestroy
    void stop() {
        senders.shutdownNow();
    }
}
