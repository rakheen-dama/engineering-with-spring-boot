package com.engineeringwithspringboot.apidesign.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Token buckets in this instance's memory, one per {@link Limit#bucket()}: fine for one instance. Several
 * instances need a shared store (see key-technologies/api-gateway, episode 5, for buckets in Redis).
 */
@Component
public class RateLimits {

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    public ConsumptionProbe take(String limiter, Limit limit) {
        return buckets.computeIfAbsent(limiter + "/" + limit.bucket(), key -> Bucket.builder()
                .addLimit(Bandwidth.builder().capacity(limit.perMinute())
                        .refillGreedy(limit.perMinute(), Duration.ofMinutes(1)).build())
                .build()).tryConsumeAndReturnRemaining(1);
    }

    /** Forget every bucket (tests start from full buckets). */
    public void clear() {
        buckets.clear();
    }
}
