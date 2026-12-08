package com.engineeringwithspringboot.elasticsearch.hotfields;

import com.engineeringwithspringboot.elasticsearch.EsStats;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

import static com.engineeringwithspringboot.elasticsearch.web.Strategies.pick;

@RestController
@RequestMapping("/likes")
class LikeController {

    private final Map<String, LikeCounter> strategies;
    private final EsStats stats;

    LikeController(Map<String, LikeCounter> strategies, EsStats stats) {
        this.strategies = strategies;
        this.stats = stats;
    }

    @PostMapping("/index")
    void createIndex(@RequestParam String strategy, @RequestParam(defaultValue = "10") int books) throws IOException {
        var counter = pick(strategies, strategy);
        counter.createIndex();
        for (int i = 0; i < books; i++) counter.add(new PopularBook("book-" + i, "Book " + i, 0));
    }

    @PostMapping("/{id}")
    void like(@PathVariable String id, @RequestParam String strategy) throws IOException {
        pick(strategies, strategy).like(id);
    }

    @PostMapping("/flush")
    void flush(@RequestParam String strategy) throws IOException {
        pick(strategies, strategy).flush();
    }

    @GetMapping("/stats")
    Map<String, Long> stats() throws IOException {
        return Map.of("indexOperations", stats.indexOperations(LikeCounter.INDEX),
                "deletedDocs", stats.deletedDocs(LikeCounter.INDEX),
                "segments", stats.segments(LikeCounter.INDEX));
    }
}
