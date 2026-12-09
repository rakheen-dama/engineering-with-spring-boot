package com.engineeringwithspringboot.redis.ratelimit;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
class RateLimitController {

    private final Map<String, RateLimiter> limiters;

    RateLimitController(Map<String, RateLimiter> limiters) {
        this.limiters = limiters;
    }

    /** 200, or 429 with Retry-After (seconds, rounded up). */
    @GetMapping("/limited")
    ResponseEntity<String> limited(@RequestParam String strategy, @RequestParam String client) {
        var decision = pick(limiters, strategy).tryAcquire(client);
        if (decision.allowed()) return ResponseEntity.ok("ok");
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, (decision.retryAfterMillis() + 999) / 1000)))
                .build();
    }
}
