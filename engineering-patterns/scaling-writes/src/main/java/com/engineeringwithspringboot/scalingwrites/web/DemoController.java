package com.engineeringwithspringboot.scalingwrites.web;

import com.engineeringwithspringboot.scalingwrites.shed.LagMonitor;
import com.engineeringwithspringboot.scalingwrites.support.DrainThrottle;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Demo knobs for the k6 runs (see the README). The throttle stands in for a database that
 * cannot keep up; nothing here exists in a real deployment.
 */
@RestController
@RequestMapping("/demo")
class DemoController {

    record Lag(String topic, long events) {
    }

    record Throttle(long eventsPerSecond) {
    }

    private final DrainThrottle throttle;
    private final LagMonitor lag;

    DemoController(DrainThrottle throttle, LagMonitor lag) {
        this.throttle = throttle;
        this.lag = lag;
    }

    @PutMapping("/throttle")
    Throttle limit(@RequestParam long eventsPerSecond) {
        throttle.limit(eventsPerSecond);
        return new Throttle(throttle.limit());
    }

    @DeleteMapping("/throttle")
    Throttle off() {
        throttle.off();
        return new Throttle(0);
    }

    /** Events accepted into a topic but not yet applied to Postgres. */
    @GetMapping("/lag")
    Lag lag(@RequestParam String topic) {
        return new Lag(topic, lag.measure(topic));
    }
}
