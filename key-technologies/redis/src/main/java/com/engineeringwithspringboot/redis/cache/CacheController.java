package com.engineeringwithspringboot.redis.cache;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import io.lettuce.core.api.sync.RedisCommands;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/cache")
class CacheController {

    private final Map<String, EvictionPolicy> policies;
    private final ProductCache cache;
    private final RedisCommands<String, String> redis;

    CacheController(Map<String, EvictionPolicy> policies, ProductCache cache, RedisCommands<String, String> redis) {
        this.policies = policies;
        this.cache = cache;
        this.redis = redis;
    }

    /** Sets {@code maxmemory} (e.g. 2mb) and the eviction policy on the running server. */
    @PostMapping("/policy")
    Map<String, String> policy(@RequestParam String strategy, @RequestParam(defaultValue = "0") String maxmemory) {
        var policy = pick(policies, strategy); // an unknown strategy changes nothing
        redis.configSet("maxmemory", maxmemory);
        policy.applyTo(redis);
        return redis.configGet("maxmemory", "maxmemory-policy");
    }

    @PutMapping("/products/{id}")
    void put(@PathVariable String id, @RequestBody String json) {
        cache.put(id, json);
    }

    @GetMapping("/products/{id}")
    ResponseEntity<String> get(@PathVariable String id) {
        return ResponseEntity.of(cache.get(id));
    }
}
