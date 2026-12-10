package com.engineeringwithspringboot.apigateway.sharedcache;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.cloud.gateway.server.mvc.handler.GatewayServerResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Episodes 9-10: a response cache for public data, keyed by path, with a pluggable {@link CacheStore}.
 * {@link #reads()} serves from the store and fills it on a miss (only 200s marked {@code Cache-Control:
 * public}); {@link #writes()} evicts the item's entry once a write to it succeeded. Every response says
 * what happened in {@code X-Cache}: {@code HIT}, {@code MISS}, {@code MISS-NOT-STORED} (fetched, but a write
 * happened meanwhile, so not cached) or {@code COALESCED} (waited for another reader's fetch).
 *
 * <p>{@link Mode#GENERATION_CHECKED} (episode 9b): a reader notes the key's write generation before it
 * fetches and stores its response only if no write bumped it since. Without that, a read that saw the old
 * price can store it after the write evicted the entry.
 *
 * <p>{@link Mode#COALESCED} (episode 10): the first reader to miss a key fetches it and the readers that miss it while
 * that fetch is in flight wait for its result instead of fetching too. In-flight fetches are tracked in
 * this gateway's memory: with N gateways a cold key costs at most N fetches.
 */
final class ResponseCaching {

    static final String CACHE_HEADER = "X-Cache";

    private final CacheStore store;
    private final String namespace;
    private final SharedCacheProperties properties;
    private final Mode mode;
    private final ConcurrentHashMap<String, CompletableFuture<Optional<Cached>>> inFlight = new ConcurrentHashMap<>();

    enum Mode { PLAIN, GENERATION_CHECKED, COALESCED }

    ResponseCaching(CacheStore store, String namespace, SharedCacheProperties properties, Mode mode) {
        this.store = store;
        this.namespace = namespace;
        this.properties = properties;
        this.mode = mode;
    }

    String key(ServerRequest request) {
        return "cache:" + namespace + ":" + request.path();
    }

    HandlerFilterFunction<ServerResponse, ServerResponse> reads() {
        return (request, next) -> {
            var key = key(request);
            var hit = store.get(key);
            if (hit.isPresent()) return serve(hit.get(), "HIT");
            if (mode == Mode.PLAIN) return fetch(request, next::handle, key, null).response();
            if (mode == Mode.GENERATION_CHECKED) {
                var generation = store.generation(key);   // before fetching: a write after this is detected
                return fetch(request, next::handle, key, generation).response();
            }

            var mine = new CompletableFuture<Optional<Cached>>();
            var leader = inFlight.putIfAbsent(key, mine);
            if (leader != null) {
                var fetched = leader.get(properties.coalescingWait().toMillis(), TimeUnit.MILLISECONDS);
                if (fetched.isPresent()) return serve(fetched.get(), "COALESCED");
                return fetch(request, next::handle, key, null).response();   // the leader's answer was not cacheable
            }
            try {
                var fetched = fetch(request, next::handle, key, null);
                mine.complete(fetched.cached());
                return fetched.response();
            } finally {
                mine.complete(Optional.empty());   // a failed fetch must not leave followers waiting
                inFlight.remove(key, mine);
            }
        };
    }

    HandlerFilterFunction<ServerResponse, ServerResponse> writes() {
        return (request, next) -> {
            var response = next.handle(request);
            if (response.statusCode().is2xxSuccessful()) {
                var key = key(request);
                if (mode == Mode.GENERATION_CHECKED) store.bumpGeneration(key);   // after the backend committed
                store.evict(key);
            }
            return response;
        };
    }

    private record Fetched(ServerResponse response, Optional<Cached> cached) {
    }

    private interface Upstream {
        ServerResponse handle(ServerRequest request) throws Exception;
    }

    /** {@code generation}: the write generation noted before fetching, or null to store unconditionally. */
    private Fetched fetch(ServerRequest request, Upstream next, String key, Long generation) throws Exception {
        var response = next.handle(request);
        response.headers().set(CACHE_HEADER, "MISS");
        if (response.statusCode().value() != 200 || !isPublic(response.headers())) return new Fetched(response, Optional.empty());
        // The proxy streams the backend's body from this attribute when the response is written: read it
        // once, keep a copy, and put back a stream over the same bytes.
        InputStream body = MvcUtils.getAttribute(request, MvcUtils.CLIENT_RESPONSE_INPUT_STREAM_ATTR);
        if (body == null) return new Fetched(response, Optional.empty());
        var bytes = body.readAllBytes();
        MvcUtils.putAttribute(request, MvcUtils.CLIENT_RESPONSE_INPUT_STREAM_ATTR, new ByteArrayInputStream(bytes));
        var contentType = Optional.ofNullable(response.headers().getContentType()).orElse(MediaType.APPLICATION_JSON);
        var cached = new Cached(contentType.toString(), new String(bytes, StandardCharsets.UTF_8));
        if (generation == null) {
            store.put(key, cached, properties.ttl());
        } else if (!store.putIfGeneration(key, cached, properties.ttl(), generation)) {
            response.headers().set(CACHE_HEADER, "MISS-NOT-STORED");
            return new Fetched(response, Optional.empty());
        }
        return new Fetched(response, Optional.of(cached));
    }

    private static boolean isPublic(HttpHeaders headers) {
        var cacheControl = String.valueOf(headers.getCacheControl());
        return cacheControl.contains("public") && !cacheControl.contains("no-store") && !cacheControl.contains("private");
    }

    private static ServerResponse serve(Cached cached, String how) {
        return GatewayServerResponse.status(HttpStatus.OK)
                .contentType(MediaType.parseMediaType(cached.contentType()))
                .header(CACHE_HEADER, how)
                .body(cached.body());
    }
}
