package com.engineeringwithspringboot.redis.leaderboard;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/leaderboard")
class LeaderboardController {

    private final Map<String, Leaderboard> boards;

    LeaderboardController(Map<String, Leaderboard> boards) {
        this.boards = boards;
    }

    @PostMapping("/{player}")
    void addPoints(@PathVariable String player, @RequestParam String strategy, @RequestParam long points) {
        pick(boards, strategy).addPoints(player, points);
    }

    @GetMapping
    List<Score> top(@RequestParam String strategy, @RequestParam(defaultValue = "10") int k) {
        // k=0 would become ZRANGE 0 -1: Redis reads -1 as "the last member", so the whole board.
        if (k < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "k must be at least 1");
        return pick(boards, strategy).top(k);
    }
}
