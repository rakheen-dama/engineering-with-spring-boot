package com.engineeringwithspringboot.temporal.sticky;

import static com.engineeringwithspringboot.temporal.web.Strategies.pick;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/steps")
class StepsController {

    private final Map<String, CacheStrategy> strategies;

    StepsController(Map<String, CacheStrategy> strategies) {
        this.strategies = strategies;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> start(@RequestParam(defaultValue = "10") int steps, @RequestParam String strategy) {
        return Map.of("workflowId", pick(strategies, strategy).start(UUID.randomUUID().toString(), steps));
    }

    /** The SDK's sticky-cache counters for this strategy's worker since it started. */
    @GetMapping("/sdk-counters")
    Map<String, Long> counters(@RequestParam String strategy) {
        return pick(strategies, strategy).counters().snapshot();
    }
}
