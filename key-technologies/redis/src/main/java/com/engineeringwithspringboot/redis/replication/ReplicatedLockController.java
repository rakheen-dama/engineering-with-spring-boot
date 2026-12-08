package com.engineeringwithspringboot.redis.replication;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import com.engineeringwithspringboot.redis.RedisInfo;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/replicated-locks")
class ReplicatedLockController {

    private final Map<String, ReplicatedLock> locks;
    private final RedisCommands<String, String> redis;

    ReplicatedLockController(Map<String, ReplicatedLock> locks, RedisCommands<String, String> redis) {
        this.locks = locks;
        this.redis = redis;
    }

    @PostMapping("/{name}")
    ResponseEntity<String> acquire(@PathVariable String name, @RequestParam String strategy,
                                   @RequestParam(defaultValue = "30000") long ttlMs) {
        var token = UUID.randomUUID().toString();
        return pick(locks, strategy).tryAcquire(redis, name, token, Duration.ofMillis(ttlMs))
                ? ResponseEntity.ok(token)
                : ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    /** The primary's view of its replicas: connected_slaves, master_repl_offset, slave0:...,offset=... */
    @GetMapping("/replication")
    Map<String, String> replication() {
        return RedisInfo.read(redis, "replication").fields();
    }
}
