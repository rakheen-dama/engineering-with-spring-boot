package com.engineeringwithspringboot.paymentsystem.merchant;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;

/** Everything sent to this shop's server, as its access log or a request dump would keep it. */
@Component
public class Recorder {

    public record Received(Instant at, String path, String body) {
    }

    public record Webhook(Instant at, String eventId, String type, boolean verified, String body) {
    }

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final List<Webhook> webhooks = new CopyOnWriteArrayList<>();

    void received(String path, String body) {
        received.add(new Received(Instant.now(), path, body));
    }

    void webhook(Webhook webhook) {
        webhooks.add(webhook);
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public List<Webhook> webhooks() {
        return List.copyOf(webhooks);
    }
}
