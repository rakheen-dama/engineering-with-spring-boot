package com.engineeringwithspringboot.temporal.dispatch;

import static com.engineeringwithspringboot.temporal.web.Strategies.pick;

import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/rides")
class DispatchController {

    private final Map<String, DispatchStrategy> strategies;
    private final JdbcClient jdbc;

    DispatchController(Map<String, DispatchStrategy> strategies, JdbcClient jdbc) {
        this.strategies = strategies;
        this.jdbc = jdbc;
    }

    /** For the k6 script: how many rides whose id starts with {@code prefix} are settled (assigned or not). */
    @GetMapping("/settled")
    Map<String, Integer> settled(@RequestParam String prefix) {
        return Map.of("settled", jdbc.sql("SELECT count(*) FROM rides WHERE ride_id LIKE ?").param(prefix + "%").query(Integer.class).single());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> request(@RequestBody RideRequest ride, @RequestParam String strategy) {
        return Map.of("workflowId", pick(strategies, strategy).request(ride));
    }

    /** A driver's answer: 200 if the workflow took it, 409 if that offer isn't open. */
    @PostMapping("/{rideId}/answers")
    ResponseEntity<Void> answer(@PathVariable String rideId, @RequestParam String city, @RequestParam String driverId,
                                @RequestParam boolean accept, @RequestParam String strategy) {
        var taken = pick(strategies, strategy).respond(city, new DriverAnswer(rideId, driverId, accept));
        return ResponseEntity.status(taken ? HttpStatus.OK : HttpStatus.CONFLICT).build();
    }
}
