package com.engineeringwithspringboot.elasticsearch.refresh;

import com.engineeringwithspringboot.elasticsearch.EsStats;
import com.engineeringwithspringboot.elasticsearch.basics.Book;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

import static com.engineeringwithspringboot.elasticsearch.web.Strategies.pick;

@RestController
@RequestMapping("/fresh-books")
class FreshWritesController {

    private final Map<String, FreshWrites> strategies;
    private final EsStats stats;

    FreshWritesController(Map<String, FreshWrites> strategies, EsStats stats) {
        this.strategies = strategies;
        this.stats = stats;
    }

    @PostMapping("/index")
    void createIndex(@RequestParam String strategy) throws IOException {
        pick(strategies, strategy).createIndex();
    }

    /** Save, then read back at once. 200 if the read saw the write, 404 if it didn't. */
    @PutMapping("/{id}")
    ResponseEntity<Book> saveAndReadBack(@PathVariable String id, @RequestParam String strategy, @RequestBody Book book)
            throws IOException {
        var writes = pick(strategies, strategy);
        writes.save(new Book(id, book.title(), book.author(), book.description(), book.price(),
                book.publishDate(), book.categories()));
        return ResponseEntity.of(writes.find(id));
    }

    @GetMapping("/stats")
    Map<String, Long> stats() throws IOException {
        return Map.of("externalRefreshes", stats.externalRefreshes(FreshWrites.INDEX),
                "segments", stats.segments(FreshWrites.INDEX),
                "indexOperations", stats.indexOperations(FreshWrites.INDEX));
    }
}
