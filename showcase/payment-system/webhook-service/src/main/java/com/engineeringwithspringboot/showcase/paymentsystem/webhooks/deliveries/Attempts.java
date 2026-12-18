package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.endpoints.SecretBox;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * One attempt: sign, send, record. Its span continues the payment's trace (stored with the event) and ends here: the
 * shop is told nothing about it.
 */
@Component
class Attempts {

    private final Deliveries deliveries;
    private final WebhookClient client;
    private final SecretBox secrets;
    private final Tracer tracer;
    private final Propagator propagator;

    Attempts(Deliveries deliveries, WebhookClient client, SecretBox secrets, Tracer tracer, Propagator propagator) {
        this.deliveries = deliveries;
        this.client = client;
        this.secrets = secrets;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    void run(Claimed claimed) {
        var span = span(claimed);
        try (var _ = tracer.withSpan(span)) {
            var outcome = send(claimed);
            if (outcome.statusCode() != null) {
                span.tag("http.response.status_code", outcome.statusCode());
            }
            if (!outcome.delivered()) {
                span.error(new NotDelivered(outcome.failure()));
            }
            deliveries.record(claimed, outcome);
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }

    Outcome send(Claimed claimed) {
        String secret;
        try {
            secret = secrets.open(claimed.secret(), claimed.endpointId());
        } catch (IllegalStateException e) {          // sealed with another key: nothing we send would verify
            return new Outcome(Instant.now(), 0, null, "not sent: the endpoint's secret can't be read");
        }
        return client.post(claimed.url(), claimed.eventId(), claimed.payload().getBytes(UTF_8), secret);
    }

    private Span span(Claimed claimed) {
        var parent = claimed.traceparent() == null ? Map.<String, String>of()
                : Map.of("traceparent", claimed.traceparent());
        return propagator.extract(parent, Map::get).name("webhook attempt")
                .tag("webhook.delivery.id", claimed.id()).tag("webhook.attempt", claimed.attempt())
                .tag("webhook.event.id", claimed.eventId()).tag("webhook.event.type", claimed.type())
                .tag("webhook.endpoint.id", claimed.endpointId())
                .tag("server.address", URI.create(claimed.url()).getHost())      // the host only: a path can hold a secret
                .start();
    }

    /** Marks the span as failed; never thrown. */
    private static final class NotDelivered extends RuntimeException {
        NotDelivered(String failure) {
            super(failure, null, false, false);
        }
    }
}
