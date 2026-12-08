package com.engineeringwithspringboot.redis.leaderboard;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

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
        return pick(boards, strategy).top(k);
    }
}
