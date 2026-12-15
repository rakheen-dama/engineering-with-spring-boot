package com.engineeringwithspringboot.webhooks.delivery.pipeline;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.webhooks.delivery.DeliveryProperties;
import com.engineeringwithspringboot.webhooks.delivery.egress.GuardedDnsResolver;
import com.engineeringwithspringboot.webhooks.delivery.signing.Signer;
import com.engineeringwithspringboot.webhooks.delivery.subscriptions.Endpoint;
import com.engineeringwithspringboot.webhooks.delivery.subscriptions.SubscriptionLookup;
import com.engineeringwithspringboot.webhooks.delivery.trace.TraceContexts;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** One attempt: sign, POST, record. Called by the workers, or by the consumer in the inline pipeline. */
@Component
public class Attempts {

    private final SubscriptionLookup lookup;
    private final Deliveries deliveries;
    private final Signer signer;
    private final RestClient http;
    private final TraceContexts traces;
    private final AttemptHook hook;
    private final int bodyLimit;

    Attempts(SubscriptionLookup lookup, Deliveries deliveries, Signer signer,
             @Qualifier("webhookClient") RestClient http, TraceContexts traces, ObjectProvider<AttemptHook> hook,
             DeliveryProperties properties) {
        this.lookup = lookup;
        this.deliveries = deliveries;
        this.signer = signer;
        this.http = http;
        this.traces = traces;
        this.hook = hook.getIfAvailable(() -> AttemptHook.NONE);
        this.bodyLimit = properties.responseBodyLimit();
    }

    public void run(Claimed delivery) {
        var endpoint = lookup.endpoint(delivery.endpointId()).filter(Endpoint::active);
        if (endpoint.isEmpty()) {
            deliveries.cancel(delivery);
            return;
        }
        var body = deliveries.payload(delivery.eventId()).getBytes(UTF_8);
        var outcome = traces.continueTrace(delivery.traceparent(), "webhook attempt",
                () -> send(endpoint.get(), delivery, body));
        hook.afterResponse(delivery, outcome);
        deliveries.record(delivery, outcome);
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
            return new Outcome(started, millis(t0), null, describe(e), null, null);
        }
    }

    private String read(InputStream in) throws IOException {
        var bytes = in.readNBytes(bodyLimit);
        return bytes.length == 0 ? null : new String(bytes, UTF_8);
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
            case SocketTimeoutException t -> "timeout";
            case ConnectException c -> "connection refused";
            default -> cause.getClass().getSimpleName() + ": " + cause.getMessage();
        };
    }

    private static long millis(long t0) {
        return (System.nanoTime() - t0) / 1_000_000;
    }
}
