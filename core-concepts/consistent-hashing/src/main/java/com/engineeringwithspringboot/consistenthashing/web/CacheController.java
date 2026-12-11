package com.engineeringwithspringboot.consistenthashing.web;

import com.engineeringwithspringboot.consistenthashing.cache.ShardedCache;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** One key at a time: which node owns it under the current layout, and what that node holds. */
@RestController
@RequestMapping("/cache")
class CacheController {

    private final ClusterState state;
    private final ShardedCache cache;

    CacheController(ClusterState state, ShardedCache cache) {
        this.state = state;
        this.cache = cache;
    }

    record Entry(String key, String node, String value) {
    }

    @PutMapping("/{key}")
    Entry put(@PathVariable String key, @RequestParam(defaultValue = "ring-vnodes") String strategy, @RequestBody String value) {
        var layout = state.layout(strategy);
        cache.put(layout, key, value);
        return new Entry(key, layout.owner(key), value);
    }

    @GetMapping("/{key}")
    ResponseEntity<Entry> get(@PathVariable String key, @RequestParam(defaultValue = "ring-vnodes") String strategy) {
        var layout = state.layout(strategy);
        var value = cache.get(layout, key);
        var entry = new Entry(key, layout.owner(key), value);
        return value == null ? ResponseEntity.status(404).body(entry) : ResponseEntity.ok(entry);
    }
}
