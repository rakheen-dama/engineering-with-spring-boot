package com.engineeringwithspringboot.redis.lock;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/locks")
class LockController {

    private final Map<String, Lock> locks;

    LockController(Map<String, Lock> locks) {
        this.locks = locks;
    }

    /** 200 with the token, or 409 if someone else holds it. */
    @PostMapping("/{name}")
    ResponseEntity<String> acquire(@PathVariable String name, @RequestParam String strategy,
                                   @RequestParam(defaultValue = "30000") long ttlMs) {
        return pick(locks, strategy).tryAcquire(name, Duration.ofMillis(ttlMs))
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.CONFLICT).build());
    }

    @DeleteMapping("/{name}")
    boolean release(@PathVariable String name, @RequestParam String strategy, @RequestParam String token) {
        return pick(locks, strategy).release(name, token);
    }
}
