package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
import com.engineeringwithspringboot.showcase.webhooks.delivery.egress.BoundedDnsResolver;
import com.engineeringwithspringboot.showcase.webhooks.delivery.egress.GuardedDnsResolver;
import com.engineeringwithspringboot.showcase.webhooks.delivery.signing.StandardWebhooks;
import com.engineeringwithspringboot.showcase.webhooks.delivery.subscriptions.Endpoint;
import com.engineeringwithspringboot.showcase.webhooks.delivery.subscriptions.Replica;
import com.engineeringwithspringboot.showcase.webhooks.delivery.trace.TraceContexts;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** One attempt: sign, POST, record. Called by the workers. */
@Component
public class Attempts {

    private static final Logger log = LoggerFactory.getLogger(Attempts.class);

    private final Replica replica;
    private final Deliveries deliveries;
    private final StandardWebhooks signer;
    private final RestClient http;
    private final TraceContexts traces;
    private final int bodyLimit;
    private final Duration timeout;

    Attempts(Replica replica, Deliveries deliveries, StandardWebhooks signer,
             @Qualifier("webhookClient") RestClient http, TraceContexts traces, DeliveryProperties properties) {
        this.replica = replica;
        this.deliveries = deliveries;
        this.signer = signer;
        this.http = http;
        this.traces = traces;
        this.bodyLimit = properties.responseBodyLimit();
        this.timeout = properties.timeout();
    }

    public void run(Claimed delivery) {
        var endpoint = replica.find(delivery.endpointId()).filter(Endpoint::active);
        if (endpoint.isEmpty()) {
            deliveries.cancel(delivery);
            return;
        }
        var event = deliveries.event(delivery.eventId());
        var body = event.payload().getBytes(UTF_8);
        traces.continueTrace(delivery.traceparent(), "webhook attempt", span -> {
            span.tag("webhook.delivery.id", delivery.id());
            span.tag("webhook.attempt", delivery.attempt());
            span.tag("webhook.endpoint.id", delivery.endpointId().toString());
            span.tag("webhook.event.id", delivery.eventId());        // the webhook-id header
            span.tag("webhook.event.type", event.type());
            span.tag("server.address", host(endpoint.get().url()));  // the host only: a URL may carry credentials
            if (delivery.leaseExpired()) {
                span.tag("webhook.lease_expired", true);
                log.warn("delivery {}: the lease of its previous attempt ran out (the worker stopped or never recorded "
                                + "it), so event {} ({}) may already have reached endpoint {}; sending it again as "
                                + "attempt {}", delivery.id(), delivery.eventId(), event.type(), delivery.endpointId(),
                        delivery.attempt());
            }
            var result = send(endpoint.get(), delivery, body);
            span.tag("webhook.outcome", result.succeeded() ? "delivered" : result.gone() ? "gone" : "failed");
            if (result.statusCode() != null) {
                span.tag("http.response.status_code", result.statusCode());
            }
            if (!result.succeeded()) {
                span.error(new AttemptFailed(result));
            }
            deliveries.record(delivery, result);    // inside the span: its log lines carry the trace id
            return result;
        });
    }

    /** Marks a failed attempt on its span (an error status and a readable message), never thrown. */
    static final class AttemptFailed extends RuntimeException {
        AttemptFailed(Outcome outcome) {
            super(outcome.statusCode() != null ? "HTTP " + outcome.statusCode() : outcome.error(), null, false, false);
        }
    }

    private static String host(String url) {
        try {
            var host = URI.create(url).getHost();
            return host == null ? "unknown" : host;
        } catch (IllegalArgumentException e) {
            return "unknown";
        }
    }

    private Outcome send(Endpoint endpoint, Claimed delivery, byte[] body) {
        var started = Instant.now();
        long t0 = System.nanoTime();
        try {
            var headers = signer.headers(delivery.eventId(), started, body, endpoint.signingSecrets(started));
            return http.post().uri(URI.create(endpoint.url()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> headers.forEach(h::set))
                    .body(body)
                    .exchange((request, response) -> new Outcome(started, millis(t0),
                            response.getStatusCode().value(), null, read(response.getBody()),
                            retryAfter(response.getHeaders())));
        } catch (RuntimeException e) {
            long took = millis(t0);
            // At the deadline the client cancels the call (OutboundHttp), whatever it was waiting for.
            var error = took >= timeout.toMillis() ? "timeout" : describe(e);
            return new Outcome(started, took, null, error, null, null);
        }
    }

    /**
     * The first {@code bodyLimit} bytes, as text. NUL characters are dropped: Postgres refuses them in text, and the
     * attempt could then never be recorded (its delivery would be sent again at every lease; review of #63).
     */
    static String text(byte[] bytes) {
        return bytes.length == 0 ? null : new String(bytes, UTF_8).replace("\0", "");
    }

    private String read(InputStream in) throws IOException {
        return text(in.readNBytes(bodyLimit));
    }

    /** {@code Retry-After} in seconds (the HTTP-date form is ignored). */
    private static Duration retryAfter(HttpHeaders headers) {
        var value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        try {
            return value == null ? null : Duration.ofSeconds(Long.parseLong(value.trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String describe(RuntimeException e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return switch (cause) {
            case GuardedDnsResolver.BlockedAddressException blocked -> blocked.getMessage();
            case BoundedDnsResolver.LookupTimedOut slow -> "DNS lookup timed out";
            case SocketTimeoutException t -> "timeout";
            case ConnectException c -> "connection refused";
            default -> cause.getClass().getSimpleName() + ": " + cause.getMessage();
        };
    }

    private static long millis(long t0) {
        return (System.nanoTime() - t0) / 1_000_000;
    }
}
