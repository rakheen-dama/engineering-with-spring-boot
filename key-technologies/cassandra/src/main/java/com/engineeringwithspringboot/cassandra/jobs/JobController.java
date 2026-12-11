package com.engineeringwithspringboot.cassandra.jobs;

import static com.engineeringwithspringboot.cassandra.web.Strategies.pick;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Episode 7. {@code POST /queues/{queueId}/take} returns 204 when the queue is empty. */
@RestController
@RequestMapping("/queues/{queueId}")
class JobController {

    private final Map<String, JobQueue> strategies;

    JobController(Map<String, JobQueue> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/jobs")
    Job enqueue(@PathVariable String queueId, @RequestParam(defaultValue = "cursor") String strategy,
                @RequestBody String payload) {
        return pick(strategies, strategy).enqueue(queueId, payload);
    }

    @PostMapping("/take")
    ResponseEntity<Job> take(@PathVariable String queueId, @RequestParam(defaultValue = "cursor") String strategy) {
        return pick(strategies, strategy).take(queueId).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
