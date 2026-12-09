package com.engineeringwithspringboot.redis.jobs;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import io.lettuce.core.api.sync.RedisCommands;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/jobs")
class JobController {

    private final Map<String, StreamWorker> workers;
    private final RedisCommands<String, String> redis;

    JobController(Map<String, StreamWorker> workers, RedisCommands<String, String> redis) {
        this.workers = workers;
        this.redis = redis;
    }

    @PostMapping("/{jobId}")
    String submit(@PathVariable String jobId, @RequestParam String strategy) {
        var worker = pick(workers, strategy);
        worker.createGroup();
        return worker.submit(jobId);
    }

    /** Runs one pass of the worker loop as {@code consumer}. */
    @PostMapping("/work")
    int work(@RequestParam String strategy, @RequestParam String consumer) {
        var worker = pick(workers, strategy);
        worker.createGroup();
        return worker.workOnce(consumer);
    }

    /** XPENDING summary: how many entries were delivered and never acknowledged, and by whom. */
    @GetMapping("/pending")
    Map<String, Object> pending() {
        var pending = redis.xpending(StreamWorker.STREAM, StreamWorker.GROUP);
        return Map.of("count", pending.getCount(), "consumers", pending.getConsumerMessageCount(),
                "done", redis.scard(StreamWorker.DONE));
    }
}
