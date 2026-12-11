package com.engineeringwithspringboot.dynamodb.views;

import static com.engineeringwithspringboot.dynamodb.web.Strategies.pick;

import com.engineeringwithspringboot.dynamodb.web.CostHeaders;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/videos/{videoId}/views")
class ViewController {

    private final Map<String, ViewCounter> strategies;

    ViewController(Map<String, ViewCounter> strategies) {
        this.strategies = strategies;
    }

    /** Responds with the partition key the view landed on, so a load test can add up write units per key. */
    @PostMapping
    ResponseEntity<ViewCounter.Counted> view(@PathVariable String videoId, @RequestParam String strategy) {
        var counted = pick(strategies, strategy).view(videoId);
        return CostHeaders.write(counted.capacity(), counted);
    }

    @GetMapping
    ResponseEntity<Long> count(@PathVariable String videoId, @RequestParam String strategy) {
        return CostHeaders.read(pick(strategies, strategy).count(videoId));
    }
}
