package com.engineeringwithspringboot.cassandra.placement;

import static com.engineeringwithspringboot.cassandra.web.Strategies.pick;

import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Episode 3. {@code ?via=cassandra-3} makes that node the coordinator. */
@RestController
@RequestMapping("/profiles/{userId}")
class ProfileController {

    record Replica(String node, String rack) {
    }

    private final Map<String, Profiles> strategies;
    private final Nodes nodes;

    ProfileController(Map<String, Profiles> strategies, Nodes nodes) {
        this.strategies = strategies;
        this.nodes = nodes;
    }

    @PutMapping
    void save(@PathVariable long userId, @RequestParam(defaultValue = "network-topology") String strategy,
              @RequestBody String name) {
        pick(strategies, strategy).save(userId, name);
    }

    @GetMapping
    ResponseEntity<String> find(@PathVariable long userId,
                                @RequestParam(defaultValue = "network-topology") String strategy,
                                @RequestParam(required = false) String via) {
        return ResponseEntity.of(pick(strategies, strategy).find(userId, via == null ? null : nodes.named(via)));
    }

    /** Where the key's copies live: the nodes, and their racks. */
    @GetMapping("/replicas")
    List<Replica> replicas(@PathVariable long userId, @RequestParam(defaultValue = "network-topology") String strategy) {
        return pick(strategies, strategy).replicas(userId).stream()
                .map(node -> new Replica(Nodes.nameOf(node), node.getRack())).sorted(java.util.Comparator.comparing(Replica::node)).toList();
    }
}
