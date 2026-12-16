package com.engineeringwithspringboot.newsaggregator.publishers;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * A WebSub hub (W3C WebSub), the publishers' push channel. A subscriber asks for a topic (a feed URL) with a
 * callback, a lease and a secret; the hub confirms the subscriber meant it (a GET with {@code hub.challenge} that
 * must be echoed); then every new or corrected item is POSTed to the callback, signed with
 * {@code X-Hub-Signature: sha256=...}, until the lease runs out. Deliveries are not retried: a dropped one
 * ({@code dropNext}) is lost, as one is when a real hub gives up.
 */
@Component
public class Hub {

    private static final Logger log = LoggerFactory.getLogger(Hub.class);

    record Subscription(String topic, String callback, String secret, Instant expiresAt) {
    }

    private final Map<String, Subscription> subscriptions = new ConcurrentHashMap<>();
    final AtomicLong verifications = new AtomicLong();
    /** Subscription requests whose verification hasn't finished. */
    final AtomicInteger verifying = new AtomicInteger();
    private final InstantSource clock;
    private final PublishersProperties properties;
    private final RestClient http;

    Hub(InstantSource clock, PublishersProperties properties, RestClient.Builder builder) {
        this.clock = clock;
        this.properties = properties;
        // Timeouts on every call this stand-in makes, like any well-behaved hub.
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(5));
        this.http = builder.requestFactory(requests).build();
    }

    /**
     * A subscription request (WebSub 5.1): answered 202 at once, verified afterwards (5.3). Only an http(s) callback
     * is called; its address isn't restricted, since in compose and the tests it is the aggregator's gateway on a
     * private address. This stand-in's port is published on loopback only.
     */
    void request(String mode, String callback, String topic, Long leaseSeconds, String secret) {
        if (callback == null || !callback.matches("(?i)https?://[^/\\s]+(/.*)?")) {
            throw new IllegalArgumentException("hub.callback must be an http(s) URL");
        }
        var lease = leaseSeconds == null ? 864_000L : leaseSeconds;
        verifying.incrementAndGet();
        Thread.ofVirtual().start(() -> {
            try {
                verify(mode, callback, topic, lease, secret);
            } finally {
                verifying.decrementAndGet();
            }
        });
    }

    private void verify(String mode, String callback, String topic, long leaseSeconds, String secret) {
        var challenge = UUID.randomUUID().toString();
        var uri = UriComponentsBuilder.fromUriString(callback)
                .queryParam("hub.mode", mode).queryParam("hub.topic", topic)
                .queryParam("hub.challenge", challenge).queryParam("hub.lease_seconds", leaseSeconds)
                .encode().build().toUri();
        try {
            var echoed = http.get().uri(uri).retrieve().body(String.class);
            verifications.incrementAndGet();
            if (!challenge.equals(echoed)) {
                log.info("subscription to {} by {} not confirmed", topic, callback);
                return;
            }
            var key = topic + " " + callback;
            if ("unsubscribe".equals(mode)) {
                subscriptions.remove(key);
            } else {
                subscriptions.put(key, new Subscription(topic, callback, secret,
                        clock.instant().plusSeconds(leaseSeconds)));
            }
        } catch (RuntimeException e) {
            log.info("verifying {} for {} failed: {}", callback, topic, e.toString());
        }
    }

    /** Pushes items to every subscriber of the publisher's feed whose lease is still running. */
    void distribute(Publisher publisher, List<Item> items) {
        if (!publisher.websub || items.isEmpty()) {
            return;
        }
        var base = properties.baseUrl().toString();
        var topic = Rss.feedUrl(base, publisher);
        var body = Rss.render(publisher, items, base, "websub");
        for (var subscription : subscriptions.values()) {
            if (!subscription.topic().equals(topic) || !subscription.expiresAt().isAfter(clock.instant())) {
                continue;
            }
            if (publisher.dropNextPushes.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                publisher.pushesDropped.incrementAndGet();
                continue;
            }
            try {
                var request = http.post().uri(URI.create(subscription.callback()))
                        .contentType(MediaType.parseMediaType("application/rss+xml"))
                        .header("Link", "<" + base + "/hub>; rel=\"hub\", <" + topic + ">; rel=\"self\"");
                if (subscription.secret() != null) {
                    request.header("X-Hub-Signature", "sha256=" + hmac(subscription.secret(), body));
                }
                request.body(body).retrieve().toBodilessEntity();
                publisher.pushesSent.incrementAndGet();
            } catch (RuntimeException e) {
                log.info("push to {} failed: {}", subscription.callback(), e.toString());
            }
        }
    }

    /** The live subscriptions to a topic (feed URL), leases not yet ended: what the admin API reports. */
    List<Subscription> subscriptions(String topic) {
        var now = clock.instant();
        return subscriptions.values().stream()
                .filter(s -> s.topic().equals(topic) && s.expiresAt().isAfter(now)).toList();
    }

    static String hmac(String secret, String body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
