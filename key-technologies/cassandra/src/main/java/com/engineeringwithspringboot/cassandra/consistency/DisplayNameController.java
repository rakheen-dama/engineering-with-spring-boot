package com.engineeringwithspringboot.cassandra.consistency;

import static com.engineeringwithspringboot.cassandra.web.Strategies.pick;

import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Episodes 4 and 5. {@code ?via=cassandra-3} makes that node the coordinator. */
@RestController
@RequestMapping("/users/{userId}/display-name")
class DisplayNameController {

    private final Map<String, DisplayNames> strategies;
    private final Nodes nodes;

    DisplayNameController(Map<String, DisplayNames> strategies, Nodes nodes) {
        this.strategies = strategies;
        this.nodes = nodes;
    }

    @PutMapping
    void rename(@PathVariable long userId, @RequestParam(defaultValue = "quorum") String strategy,
                @RequestParam(required = false) String via, @RequestBody String name) {
        pick(strategies, strategy).rename(userId, name, via == null ? null : nodes.named(via));
    }

    @GetMapping
    ResponseEntity<String> name(@PathVariable long userId, @RequestParam(defaultValue = "quorum") String strategy,
                                @RequestParam(required = false) String via) {
        return ResponseEntity.of(pick(strategies, strategy).name(userId, via == null ? null : nodes.named(via)));
    }
}
