package com.engineeringwithspringboot.jobscheduler.outside;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** The systems the tasks call, and the buttons: make one fail or hang, and see what arrived. */
@RestController
class OutsideController {

    record Request(String userId, Instant due, String parameters) {
    }

    record NewRule(int status, long takesMillis) {
    }

    private static final int SHOWN = 100;

    private final World world;

    OutsideController(World world) {
        this.world = world;
    }

    @PostMapping("/tasks/{task}")
    ResponseEntity<Void> task(@PathVariable String task, @RequestBody Request request,
                              @RequestHeader(name = "Idempotency-Key", required = false) String key)
            throws InterruptedException {
        var rule = world.rule(task);
        world.arrived(task, request.userId(), request.parameters(), key, request.due());
        Thread.sleep(rule.takes());
        return ResponseEntity.status(rule.status()).build();
    }

    @PutMapping("/rules/{task}")
    void rule(@PathVariable String task, @RequestBody NewRule rule) {
        world.rule(task, new World.Rule(rule.status(), Duration.ofMillis(rule.takesMillis())));
    }

    /** The latest ones. */
    @GetMapping("/calls")
    List<World.Call> calls() {
        var calls = world.calls();
        return calls.subList(Math.max(0, calls.size() - SHOWN), calls.size());
    }

    @GetMapping("/stats")
    World.Stats stats() {
        return world.stats();
    }

    @DeleteMapping("/calls")
    void forget() {
        world.forget();
    }
}
