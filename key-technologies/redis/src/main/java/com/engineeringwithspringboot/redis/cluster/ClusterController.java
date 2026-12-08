package com.engineeringwithspringboot.redis.cluster;

import static com.engineeringwithspringboot.redis.web.Strategies.pick;

import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/cluster")
class ClusterController {

    private final Map<String, JobQueue> queues;
    private final Map<String, ProductReads> reads;
    private final ClusterNodes nodes;
    private final RedisAdvancedClusterCommands<String, String> cluster;

    ClusterController(Map<String, JobQueue> queues, Map<String, ProductReads> reads, ClusterNodes nodes,
                      RedisAdvancedClusterCommands<String, String> cluster) {
        this.queues = queues;
        this.reads = reads;
        this.nodes = nodes;
        this.cluster = cluster;
    }

    @PostMapping("/queue/{job}")
    void push(@PathVariable String job, @RequestParam String strategy) {
        pick(queues, strategy).push(job);
    }

    @PostMapping("/queue/claim")
    String claim(@RequestParam String strategy) {
        return pick(queues, strategy).claim();
    }

    /** CLUSTER KEYSLOT for any key: which of the 16,384 slots it hashes to. */
    @GetMapping("/keyslot")
    long keyslot(@RequestParam String key) {
        return cluster.clusterKeyslot(key);
    }

    @PutMapping("/products/{id}")
    void save(@PathVariable String id, @RequestParam String strategy, @RequestBody String json) {
        pick(reads, strategy).save(id, json);
    }

    @GetMapping("/products/{id}")
    String read(@PathVariable String id, @RequestParam String strategy) {
        return pick(reads, strategy).read(id);
    }

    /** GET calls per node (INFO commandstats on each primary). */
    @GetMapping("/gets")
    Map<String, Long> gets() {
        return nodes.calls("get");
    }

    @DeleteMapping("/stats")
    void resetStats() {
        nodes.resetStats();
    }
}
