package com.engineeringwithspringboot.redis.persistence;

import io.lettuce.core.api.sync.RedisCommands;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PersistenceController {

    private final RedisCommands<String, String> redis;

    PersistenceController(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    /** How the running server persists: the save rules, whether the AOF is on, and how often it fsyncs. */
    @GetMapping("/persistence")
    Map<String, String> persistence() {
        return redis.configGet("save", "appendonly", "appendfsync");
    }
}
