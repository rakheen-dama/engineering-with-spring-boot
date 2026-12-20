package com.engineeringwithspringboot.newsfeed.follows.web;

import com.engineeringwithspringboot.newsfeed.follows.aws.DynamoMeter;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** What this service's DynamoDB requests cost so far (load-tests/news-feed reads it before and after a run). */
@RestController
class StatsController {

    private final DynamoMeter meter;

    StatsController(DynamoMeter meter) {
        this.meter = meter;
    }

    @GetMapping("/internal/stats")
    Map<String, DynamoMeter.Cost> stats() {
        return meter.costs();
    }
}
