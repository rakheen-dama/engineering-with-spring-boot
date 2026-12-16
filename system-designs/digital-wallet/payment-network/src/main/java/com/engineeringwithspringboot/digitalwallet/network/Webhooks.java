package com.engineeringwithspringboot.digitalwallet.network;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Events, delivered by POST to the wallet's webhook URL and signed like Stripe's: {@code Network-Signature:
 * t=<unix seconds>,v1=<hex HMAC-SHA256 of "t.body">}. A delivery that gets no 2xx is retried with backoff (doubling,
 * capped), up to {@code webhook-attempts} times. Faults can duplicate, re-issue, drop or hold an event.
 */
@Component
public class Webhooks implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(Webhooks.class);

    public record Event(String id, String type, Instant created, Map<String, Object> data) {
    }

    private final NetworkProperties properties;
    private final JsonMapper json;
    private final RestClient client;
    private final AtomicLong ids = new AtomicLong();
    private final ScheduledExecutorService sender = Executors.newScheduledThreadPool(2, Thread.ofVirtual().factory());
    private final List<Event> held = new CopyOnWriteArrayList<>();
    private final List<Event> sent = new CopyOnWriteArrayList<>();
    private final Faults faults;

    Webhooks(NetworkProperties properties, JsonMapper json, RestClient.Builder builder, Faults faults) {
        this.properties = properties;
        this.faults = faults;
        this.json = json;
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(1));
        requests.setReadTimeout(properties.webhookTimeout());
        this.client = builder.clone().requestFactory(requests).build();
    }

    void publish(String type, Object object) {
        var event = new Event("evt_" + ids.incrementAndGet(), type, Instant.now(), Map.of("object", object));
        if (Faults.take(faults.dropEvents)) {
            log.info("fault: dropping {} {}", event.id(), type);
            return;
        }
        if (Faults.take(faults.holdEvents)) {
            log.info("fault: holding {} {}", event.id(), type);
            held.add(event);
            return;
        }
        deliver(event, 1);
        if (Faults.take(faults.duplicateEvents)) {
            deliver(event, 1);
        }
        if (Faults.take(faults.duplicateAsNewEvent)) {
            deliver(new Event("evt_" + ids.incrementAndGet(), type, Instant.now(), event.data()), 1);
        }
    }

    /** Sends every held event now. */
    public int release() {
        var events = List.copyOf(held);
        held.clear();
        events.forEach(e -> deliver(e, 1));
        return events.size();
    }

    public List<Event> sent() {
        return sent;
    }

    private void deliver(Event event, int attempt) {
        sender.execute(() -> {
            if (send(event)) {
                sent.add(event);
                return;
            }
            if (attempt >= properties.webhookAttempts()) {
                log.warn("giving up on {} after {} attempts", event.id(), attempt);
                return;
            }
            var backoff = Math.min(properties.webhookMaxBackoff().toMillis(),
                    properties.webhookBackoff().toMillis() << (attempt - 1));
            sender.schedule(() -> deliver(event, attempt + 1), backoff, TimeUnit.MILLISECONDS);
        });
    }

    private boolean send(Event event) {
        var body = json.writeValueAsString(event);
        var timestamp = Instant.now().getEpochSecond();
        try {
            var status = client.post().uri(properties.webhookUrl())
                    .header("Content-Type", "application/json")
                    .header("Network-Signature", "t=" + timestamp + ",v1=" + sign(timestamp + "." + body))
                    .body(body).retrieve().onStatus(s -> true, (request, response) -> { })
                    .toBodilessEntity().getStatusCode();
            return status.is2xxSuccessful();
        } catch (RuntimeException e) {
            log.debug("delivery of {} failed: {}", event.id(), e.toString());
            return false;
        }
    }

    private String sign(String payload) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(properties.webhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void destroy() {
        sender.shutdownNow();
    }
}
