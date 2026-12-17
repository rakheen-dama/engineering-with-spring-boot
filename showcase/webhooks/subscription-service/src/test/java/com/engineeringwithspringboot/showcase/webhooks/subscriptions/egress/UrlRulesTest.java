package com.engineeringwithspringboot.showcase.webhooks.subscriptions.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/**
 * QA 2026-12-17 (k3d) O2: registering a URL whose name didn't resolve held the request for 4.1 s, and the trace
 * couldn't show where the time went. The lookup is bounded and has its own span.
 */
class UrlRulesTest {

    private static final DnsResolver HANGS = new DnsResolver() {
        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            try {
                Thread.sleep(Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new UnknownHostException(host);
        }

        @Override
        public String resolveCanonicalHostname(String host) {
            return host;
        }
    };

    @Test
    void aNameThatTakesTooLongToResolveIsRefusedAtTheBoundAndObserved() {
        var stopped = new CopyOnWriteArrayList<Observation.Context>();
        var observations = ObservationRegistry.create();
        observations.observationConfig().observationHandler(new ObservationHandler<>() {
            @Override
            public void onStop(Observation.Context context) {
                stopped.add(context);
            }

            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }
        });
        var rules = new UrlRules(new EgressPolicy(List.of()), new BoundedDnsResolver(HANGS, Duration.ofMillis(300)),
                observations);

        long t0 = System.nanoTime();
        assertThatThrownBy(() -> rules.check("https://hangs.example/hooks"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(422);
                    assertThat(e.getReason()).contains("hangs.example").contains("did not resolve in time");
                });
        assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofSeconds(2));
        assertThat(stopped).singleElement().satisfies(context -> {
            assertThat(context.getName()).isEqualTo("webhook.url.resolve");
            assertThat(context.getError()).isNotNull();
        });
    }

    @Test
    void literalsNeedNoLookup() {
        var rules = new UrlRules(new EgressPolicy(List.of()), HANGS, ObservationRegistry.NOOP);
        assertThatThrownBy(() -> rules.check("http://169.254.169.254/latest"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getReason()).contains("internal address"));
    }
}
