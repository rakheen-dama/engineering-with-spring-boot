package com.engineeringwithspringboot.temporal.promise;

import static com.engineeringwithspringboot.temporal.web.Strategies.pick;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
class PromiseController {

    private final Map<String, PromiseStrategy> strategies;

    PromiseController(Map<String, PromiseStrategy> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/promises/{orderId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> fulfil(@PathVariable String orderId, @RequestParam String strategy) {
        return Map.of("workflowId", pick(strategies, strategy).start(orderId));
    }
}
