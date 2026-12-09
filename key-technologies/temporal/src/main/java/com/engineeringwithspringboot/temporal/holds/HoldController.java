package com.engineeringwithspringboot.temporal.holds;

import static com.engineeringwithspringboot.temporal.web.Strategies.pick;

import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
class HoldController {

    private final Map<String, HoldStrategy> strategies;

    HoldController(Map<String, HoldStrategy> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/holds/{holdId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> hold(@PathVariable String holdId, @RequestParam String strategy,
                             @RequestParam(defaultValue = "600") long seconds) {
        return Map.of("workflowId", pick(strategies, strategy).hold(holdId, Duration.ofSeconds(seconds)));
    }

    @PostMapping("/holds/{holdId}/payment")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void paid(@PathVariable String holdId, @RequestParam String strategy) {
        pick(strategies, strategy).paid(holdId);
    }
}
