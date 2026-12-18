package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The merchant behind a publishable key, asked of payment-service (one retry) and kept in memory for
 * {@code gateway.credentials.cache-ttl}, counted from before the question: a disabled or rotated key stops working
 * within that time on every gateway. That a key is unknown is remembered for seconds. An answer past its time is never
 * used, so with payment-service down the last merchants are refused once it runs out.
 * <p>
 * Whoever needs the same key at the same moment waits for one question. Without that, a busy merchant's key running out
 * while payment-service is slow would make every request ask, twice, on top of the load that made it slow.
 */
@Component
class SigningKeys {

    private static final Logger log = LoggerFactory.getLogger(SigningKeys.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SigningKey(String merchantId, String secretKey) {

        boolean complete() {
            return merchantId != null && !merchantId.isBlank() && secretKey != null && !secretKey.isBlank();
        }

        @Override
        public String toString() {
            return "SigningKey[" + merchantId + "]";
        }
    }

    private static final Duration UNKNOWN_FOR = Duration.ofSeconds(5);
    private static final int MOST_UNKNOWN = 1_000;      // anyone can make up keys; beyond this they are asked about

    private record Kept(SigningKey key, Instant until) {
    }

    private final RestClient payments;
    private final Duration ttl;
    private final InstantSource clock;
    private final Map<String, Kept> kept = new ConcurrentHashMap<>();
    private final Map<String, Instant> unknown = new ConcurrentHashMap<>();       // until when
    private final Map<String, CompletableFuture<Optional<SigningKey>>> asking = new ConcurrentHashMap<>();

    SigningKeys(RestClient.Builder builder, GatewayProperties properties, InstantSource clock) {
        var service = properties.services().get("payment-service");
        var timeout = properties.credentials().timeout();
        this.payments = builder.clone().baseUrl(service.uri()).defaultHeader("X-Caller-Token", service.token())
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(
                        HttpClientSettings.defaults().withConnectTimeout(timeout).withReadTimeout(timeout)))
                .build();
        this.ttl = properties.credentials().cacheTtl();
        this.clock = clock;
    }

    Optional<SigningKey> of(String publishableKey) {
        var now = clock.instant();
        var known = kept.get(publishableKey);
        if (known != null && now.isBefore(known.until())) {
            return Optional.of(known.key());
        }
        var unknownUntil = unknown.get(publishableKey);
        if (unknownUntil != null && now.isBefore(unknownUntil)) {
            return Optional.empty();
        }
        var mine = new CompletableFuture<Optional<SigningKey>>();
        var first = asking.putIfAbsent(publishableKey, mine);
        if (first != null) {
            return answerTo(first);
        }
        try {
            var found = ask(publishableKey);
            found.ifPresentOrElse(key -> kept.put(publishableKey, new Kept(key, now.plus(ttl))),
                    () -> forget(publishableKey, now));
            mine.complete(found);
            return found;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            asking.remove(publishableKey, mine);
        }
    }

    private static Optional<SigningKey> answerTo(CompletableFuture<Optional<SigningKey>> question) {
        try {
            return question.join();
        } catch (CompletionException e) {
            throw e.getCause() instanceof RuntimeException failure ? failure : e;
        }
    }

    private void forget(String publishableKey, Instant now) {
        kept.remove(publishableKey);
        if (unknown.size() >= MOST_UNKNOWN) {
            unknown.values().removeIf(until -> !now.isBefore(until));
        }
        if (unknown.size() < MOST_UNKNOWN) {
            unknown.put(publishableKey, now.plus(UNKNOWN_FOR));
        }
    }

    private Optional<SigningKey> ask(String publishableKey) {
        for (int attempt = 1; ; attempt++) {
            try {
                var key = payments.get().uri("/internal/signing-keys/{key}", publishableKey).retrieve()
                        .body(SigningKey.class);
                if (key == null || !key.complete()) {
                    throw new RestClientException("an answer without a merchant or a key");
                }
                return Optional.of(key);
            } catch (HttpClientErrorException.NotFound e) {
                return Optional.empty();
            } catch (RestClientException e) {
                if (attempt == 2) {
                    log.warn("payment-service can't say whose key this is: {}", e.getClass().getSimpleName());
                    throw new Refused(Refused.Code.AUTH_UNAVAILABLE, "can't look up the key now; try again");
                }
            }
        }
    }
}
