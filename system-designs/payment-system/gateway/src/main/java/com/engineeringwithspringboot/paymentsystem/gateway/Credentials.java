package com.engineeringwithspringboot.paymentsystem.gateway;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Merchants' credentials, owned by payment-service and looked up there (never in its database): a call with a short
 * timeout and one retry, its answer reused for {@code gateway.credentials.cache-ttl}. Unknown keys aren't cached.
 */
@Component
class Credentials {

    /** The merchant a key belongs to, and (for a publishable key) the secret its requests are signed with. */
    record Credential(String merchantId, String secretKey) {
    }

    private record Cached(Credential credential, Instant until) {
    }

    private final RestClient payments;
    private final Duration ttl;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    Credentials(RestClient.Builder builder, GatewayProperties properties) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(properties.credentials().timeout());
        requests.setReadTimeout(properties.credentials().timeout());
        this.payments = builder.clone().baseUrl(properties.services().payments().toString()).requestFactory(requests).build();
        this.ttl = properties.credentials().cacheTtl();
    }

    /** API-key login: the merchant whose secret key hashes to {@code sha256}. */
    Optional<Credential> byApiKeyHash(String sha256) {
        return cached("api:" + sha256, "/internal/api-keys/{key}", sha256);
    }

    /** A publishable key's merchant and signing secret. */
    Optional<Credential> byPublishableKey(String publishableKey) {
        return cached("pk:" + publishableKey, "/internal/signing-keys/{key}", publishableKey);
    }

    private Optional<Credential> cached(String cacheKey, String uri, String key) {
        var hit = cache.get(cacheKey);
        if (hit != null && Instant.now().isBefore(hit.until())) {
            return Optional.of(hit.credential());
        }
        var found = fetch(uri, key);
        found.ifPresent(c -> cache.put(cacheKey, new Cached(c, Instant.now().plus(ttl))));
        return found;
    }

    private Optional<Credential> fetch(String uri, String key) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                return Optional.ofNullable(payments.get().uri(uri, key).retrieve().body(Credential.class));
            } catch (HttpClientErrorException.NotFound e) {
                return Optional.empty();
            } catch (RuntimeException e) {
                last = e;
            }
        }
        throw last;
    }
}
