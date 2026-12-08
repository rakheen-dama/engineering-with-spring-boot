package com.engineeringwithspringboot.elasticsearch.nested;

import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static com.engineeringwithspringboot.elasticsearch.web.Strategies.pick;

@RestController
@RequestMapping("/reviewed-books")
class ReviewController {

    private final Map<String, ReviewSearch> strategies;

    ReviewController(Map<String, ReviewSearch> strategies) {
        this.strategies = strategies;
    }

    @PostMapping("/index")
    void createIndex(@RequestParam String strategy) throws IOException {
        pick(strategies, strategy).createIndex();
    }

    @PostMapping
    void addAll(@RequestParam String strategy, @RequestBody List<ReviewedBook> books) throws IOException {
        pick(strategies, strategy).addAll(books);
    }

    @GetMapping
    List<String> ratedAtLeast(@RequestParam String strategy, @RequestParam String user, @RequestParam int minRating)
            throws IOException {
        return pick(strategies, strategy).ratedAtLeast(user, minRating);
    }
}
