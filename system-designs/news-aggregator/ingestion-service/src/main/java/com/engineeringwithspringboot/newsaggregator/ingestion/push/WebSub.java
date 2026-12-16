package com.engineeringwithspringboot.newsaggregator.ingestion.push;

import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties;
import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties.PushOption;
import com.engineeringwithspringboot.newsaggregator.ingestion.article.Ingest;
import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publisher;
import com.engineeringwithspringboot.newsaggregator.ingestion.publishers.Publishers;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.Feed;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.RssParser;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.engineeringwithspringboot.newsaggregator.ingestion.egress.Egress;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * Episode 5: WebSub (W3C). A feed that advertises a hub gets a subscription: this service asks the hub for the
 * feed's updates, the hub checks that we asked (a challenge we echo), then POSTs every new item to our callback,
 * signed with the secret we gave it, until the lease runs out.
 * <ul>
 *   <li>❌ {@code push-only}: once subscribed, the publisher is never polled again, and the lease is never renewed.
 *       A push the hub loses is an article never seen; when the lease ends, pushes stop and nothing notices.</li>
 *   <li>✅ {@code push-fallback}: the publisher is still polled, rarely ({@code ingestion.push.fallback}); each of
 *       those polls renews the lease when it ends soon. A lost push is found by the next fallback poll.</li>
 * </ul>
 */
@Component
public class WebSub {

    private static final Logger log = LoggerFactory.getLogger(WebSub.class);
    private static final Duration NEVER = Duration.ofDays(3650);
    /**
     * How soon a pending subscription is asked for again (by polling the publisher, which re-sends the request): a
     * verification that never came (our callback was down, the hub lost it) shouldn't wait for a slow tier.
     */
    private static final Duration PENDING_RETRY = Duration.ofMinutes(1);

    private final IngestionProperties.Push push;
    private final Publishers publishers;
    private final Ingest ingest;
    private final InstantSource clock;
    private final RestClient http;
    private final SecureRandom random = new SecureRandom();

    private final Egress egress;
    private final Duration deadline;

    WebSub(IngestionProperties properties, Publishers publishers, Ingest ingest, InstantSource clock,
           RestClient.Builder builder, Egress egress) {
        this.push = properties.push();
        this.publishers = publishers;
        this.ingest = ingest;
        this.clock = clock;
        this.http = builder.requestFactory(Egress.noRedirects(properties.fetchTimeout())).build();
        this.egress = egress;
        this.deadline = properties.fetchTimeout().multipliedBy(2);
    }

    /**
     * After a poll: subscribe to the feed's hub if it has one and we aren't subscribed (or the lease ends soon). A
     * 304 has no feed to read the hub from, so the hub and topic we subscribed with are used.
     */
    public void afterPoll(Publisher publisher, Feed feed, Instant now) {
        var hub = feed != null ? feed.hubUrl() : publisher.hubUrl();
        var topic = feed != null ? feed.selfUrl() : publisher.topicUrl();
        if (hub == null || topic == null) {
            return;
        }
        boolean first = publisher.pushState() == null;
        boolean retryOrRenew = push.option() == PushOption.PUSH_FALLBACK && (!publisher.pushActive()
                || publisher.leaseExpiresAt().isBefore(now.plus(push.renewBefore())));
        if (first || retryOrRenew) {
            subscribe(publisher, hub, topic);
        }
    }

    /** When to poll a publisher next, given what its tier says and the state of its push subscription. */
    public Instant nextPoll(Publisher publisher, Instant byTier, Instant now) {
        if (publisher.pushState() == null) {
            return byTier;
        }
        return switch (push.option()) {
            case PUSH_ONLY -> now.plus(NEVER);
            case PUSH_FALLBACK -> publisher.pushActive() ? now.plus(push.fallback())
                    : earliest(byTier, now.plus(PENDING_RETRY));
        };
    }

    private static Instant earliest(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private void subscribe(Publisher publisher, String hubUrl, String topicUrl) {
        var secret = publisher.pushSecret() != null ? publisher.pushSecret() : newSecret();
        publishers.subscribing(publisher.id(), hubUrl, topicUrl, secret, clock.instant());
        var form = new LinkedMultiValueMap<String, String>();
        form.add("hub.mode", "subscribe");
        form.add("hub.callback", push.callbackBase() + "/websub/" + publisher.id());
        form.add("hub.topic", topicUrl);
        form.add("hub.lease_seconds", String.valueOf(push.leaseSeconds()));
        form.add("hub.secret", secret);
        try {
            // The host lookup and the request, inside one deadline.
            Egress.within(deadline, () -> http.post().uri(egress.check(hubUrl))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().toBodilessEntity());
        } catch (RuntimeException e) {
            log.info("subscribing {} at {} failed: {}", publisher.id(), hubUrl, e.toString());
        }
    }

    /**
     * The hub's verification of intent (WebSub 5.3): echo the challenge if we asked for this topic and the request is
     * still waiting for its verification. Returns null (answered 404) otherwise: anyone can call this URL, and only
     * a request we made may change the subscription. A hub may grant a shorter lease than asked, not a longer one.
     */
    public String verify(String publisherId, String mode, String topic, String challenge, long leaseSeconds) {
        var publisher = publishers.find(publisherId).orElse(null);
        if (publisher == null || !"subscribe".equals(mode) || publisher.subscribeRequestedAt() == null
                || !topic.equals(publisher.topicUrl())) {
            return null;
        }
        long lease = Math.min(Math.max(leaseSeconds, 0), push.leaseSeconds());
        publishers.subscribed(publisherId, clock.instant().plusSeconds(lease));
        return challenge;
    }

    /**
     * A push (WebSub 7). Its signature must match our secret: otherwise anyone who knows the callback could inject
     * articles. A bad signature is acknowledged and ignored, as the spec asks (7.1).
     */
    public boolean receive(String publisherId, byte[] body, String signature) {
        var publisher = publishers.find(publisherId).orElse(null);
        if (publisher == null || publisher.pushSecret() == null || !signed(body, signature, publisher.pushSecret())) {
            log.info("push for {} ignored: unknown publisher or bad signature", publisherId);
            return false;
        }
        Feed feed;
        try {
            feed = RssParser.parse(body);
        } catch (IllegalArgumentException e) {
            log.info("push for {} ignored: {}", publisherId, e.getMessage());     // acknowledged all the same
            return false;
        }
        ingest.ingest(publisher, feed.items(), "push");
        return true;
    }

    private static final Map<String, String> ALGORITHMS = Map.of(
            "sha1", "HmacSHA1", "sha256", "HmacSHA256", "sha384", "HmacSHA384", "sha512", "HmacSHA512");

    static boolean signed(byte[] body, String header, String secret) {
        if (header == null || !header.contains("=")) {
            return false;
        }
        var parts = header.split("=", 2);
        var algorithm = ALGORITHMS.get(parts[0]);
        if (algorithm == null) {
            return false;
        }
        try {
            var mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), algorithm));
            var expected = HexFormat.of().formatHex(mac.doFinal(body));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                    parts[1].getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    private String newSecret() {
        var bytes = new byte[24];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
