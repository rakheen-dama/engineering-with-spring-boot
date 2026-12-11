package com.engineeringwithspringboot.consistenthashing.web;

import com.engineeringwithspringboot.consistenthashing.cache.ShardedCache;
import com.engineeringwithspringboot.consistenthashing.nodes.CacheNodes;
import com.engineeringwithspringboot.consistenthashing.nodes.NodeStats;
import com.engineeringwithspringboot.consistenthashing.placement.Layout;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Episodes 1-3 by hand: fill the cache, change the membership, read every key again and see where it missed.
 * <pre>
 * POST /cluster/fill?strategy=modulo&amp;keys=20000
 * POST /cluster/members?strategy=modulo        ["node-1","node-2","node-3","node-4","node-5"]
 * POST /cluster/read-all?strategy=modulo&amp;keys=20000
 * GET  /cluster?strategy=modulo
 * </pre>
 */
@RestController
@RequestMapping("/cluster")
class ClusterController {

    private final ClusterState state;
    private final CacheNodes nodes;
    private final ShardedCache cache;

    ClusterController(ClusterState state, CacheNodes nodes, ShardedCache cache) {
        this.state = state;
        this.nodes = nodes;
        this.cache = cache;
    }

    record ClusterView(String strategy, List<String> members, int routingEntries, List<NodeStats> nodes) {
    }

    record ReadAll(String strategy, int keys, long misses, ClusterView cluster) {
    }

    @GetMapping
    ClusterView cluster(@RequestParam(defaultValue = "ring-vnodes") String strategy) {
        return view(strategy, state.layout(strategy));
    }

    @PostMapping("/members")
    ClusterView members(@RequestParam(defaultValue = "ring-vnodes") String strategy, @RequestBody List<String> members) {
        return view(strategy, state.resize(strategy, members));
    }

    /** Empties every node, then writes {@code keys} product pages to their owners. */
    @PostMapping("/fill")
    ClusterView fill(@RequestParam(defaultValue = "ring-vnodes") String strategy, @RequestParam(defaultValue = "20000") int keys) {
        var layout = state.layout(strategy);
        nodes.flushAll();
        var entries = new LinkedHashMap<String, String>();
        for (var key : keys(keys)) entries.put(key, page(key));
        cache.writeAll(layout, entries);
        return view(strategy, layout);
    }

    /** Resets every node's counters, then reads each key once, cache-aside, through the current layout. */
    @PostMapping("/read-all")
    ReadAll readAll(@RequestParam(defaultValue = "ring-vnodes") String strategy, @RequestParam(defaultValue = "20000") int keys) {
        var layout = state.layout(strategy);
        var toRead = keys(keys);
        nodes.resetStats();
        long misses = cache.readThrough(layout, toRead, ClusterController::page);
        return new ReadAll(strategy, toRead.size(), misses, view(strategy, layout));
    }

    private ClusterView view(String strategy, Layout layout) {
        return new ClusterView(strategy, layout.members(), layout.routingEntries(), nodes.names().stream().map(nodes::stats).toList());
    }

    private static List<String> keys(int count) {
        return IntStream.range(0, Math.clamp(count, 1, 1_000_000)).mapToObj(i -> "product:" + i).toList();
    }

    /** Stands in for the database. */
    private static String page(String key) {
        return "page of " + key;
    }
}
