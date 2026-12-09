package com.engineeringwithspringboot.redis.web;

import com.engineeringwithspringboot.redis.RedisInfo;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** {@code INFO <section>} of the primary, e.g. /info/stats or /info/commandstats; the k6 scripts read it. */
@RestController
class InfoController {

    private final RedisCommands<String, String> redis;

    InfoController(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    @GetMapping("/info/{section}")
    Map<String, String> info(@PathVariable String section) {
        return RedisInfo.read(redis, section).fields();
    }
}
